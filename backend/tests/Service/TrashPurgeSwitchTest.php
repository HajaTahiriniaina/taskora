<?php

namespace App\Tests\Service;

use App\Service\TrashPurgeSwitch;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;
use PHPUnit\Framework\TestCase;

/**
 * SC-TRASH-012 (T5, B-ADR-17 point 6 et 8) — l'interrupteur de la purge planifiée côté Symfony lit
 * le fichier d'amonts de `web` : exactement une ligne conforme à
 * `^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$` donne le propriétaire ; tout
 * autre cas (fichier absent, illisible, ligne absente, double ou non conforme) donne `unreadable`,
 * donc purge inactive. Relu à chaque appel (aucun cache). Fichiers temporaires, aucune base.
 */
final class TrashPurgeSwitchTest extends TestCase
{
    private string $dir;

    protected function setUp(): void
    {
        $this->dir = sys_get_temp_dir().'/t5-switch-'.bin2hex(random_bytes(6));
        mkdir($this->dir, 0700, true);
    }

    protected function tearDown(): void
    {
        foreach (glob($this->dir.'/*') ?: [] as $f) {
            is_dir($f) ? @rmdir($f) : @unlink($f);
        }
        @rmdir($this->dir);
    }

    private static function line(string $owner): string
    {
        return 'map "" $trash_purge_owner { default "'.$owner.'"; }';
    }

    private function file(string $content): string
    {
        $path = $this->dir.'/upstreams.conf';
        file_put_contents($path, $content);

        return $path;
    }

    private function owner(string $content): string
    {
        return (new TrashPurgeSwitch($this->file($content)))->owner();
    }

    /** @return iterable<string, array{0: string}> */
    public static function owners(): iterable
    {
        yield 'api' => ['api'];
        yield 'board' => ['board'];
        yield 'none' => ['none'];
    }

    #[DataProvider('owners')]
    #[TestDox('SC-TRASH-012 — une ligne conforme donne son propriétaire')]
    public function testOwner(string $owner): void
    {
        self::assertSame($owner, $this->owner(self::line($owner)."\n"));
    }

    #[TestDox('SC-TRASH-012 — ligne conforme sans saut de ligne final')]
    public function testNoTrailingNewline(): void
    {
        self::assertSame('board', $this->owner(self::line('board')));
    }

    #[TestDox('SC-TRASH-012 — la ligne est cherchée parmi les autres lignes du fichier d\'amonts (autres cartes, commentaires, lignes vides)')]
    public function testLineAmongOthers(): void
    {
        $content = "# fichier d'amonts\n\nmap \"\" \$board_t1_upstream { default \"api:80\"; }\n"
            .self::line('board')."\n"
            ."map \"\" \$board_t2_upstream { default \"board:8080\"; }\n";
        self::assertSame('board', $this->owner($content));
    }

    /** @return iterable<string, array{0: string}> */
    public static function unreadableContents(): iterable
    {
        yield 'fichier vide' => [''];
        yield 'que des sauts de ligne' => ["\n\n"];
        yield 'ligne absente (autres cartes seulement)' => ["map \"\" \$board_t1_upstream { default \"api:80\"; }\n"];
        yield 'deux lignes identiques' => [self::line('api')."\n".self::line('api')."\n"];
        yield 'deux lignes différentes' => [self::line('api')."\n".self::line('board')."\n"];
        yield 'valeur inconnue' => [self::line('autre')."\n"];
        yield 'valeur vide' => [self::line('')."\n"];
        yield 'valeur en majuscules' => [self::line('API')."\n"];
        yield 'valeur avec préfixe (apix)' => [self::line('apix')."\n"];
        yield 'ligne commentée' => ['# '.self::line('board')."\n"];
        yield 'ligne indentée' => ['  '.self::line('board')."\n"];
        yield 'texte après l\'accolade' => [self::line('board')." # reste\n"];
        yield 'espace final' => [self::line('board')." \n"];
        yield 'point-virgule absent' => ["map \"\" \$trash_purge_owner { default \"board\" }\n"];
        yield 'deux espaces' => ["map  \"\" \$trash_purge_owner { default \"board\"; }\n"];
        yield 'autre variable (préfixe)' => ["map \"\" \$trash_purge_owner_x { default \"board\"; }\n"];
        yield 'sur deux lignes' => ["map \"\" \$trash_purge_owner {\n default \"board\"; }\n"];
        yield 'binaire' => ["\0\x01\x02\xff"];
    }

    #[DataProvider('unreadableContents')]
    #[TestDox('SC-TRASH-012 — contenu non conforme : unreadable (purge inactive, jamais une valeur par défaut)')]
    public function testUnreadableContents(string $content): void
    {
        self::assertSame('unreadable', $this->owner($content));
    }

    #[TestDox('SC-TRASH-012 — fichier absent : unreadable')]
    public function testMissingFile(): void
    {
        self::assertSame('unreadable', (new TrashPurgeSwitch($this->dir.'/absent.conf'))->owner());
    }

    #[TestDox('SC-TRASH-012 — chemin qui est un répertoire (illisible même en root) : unreadable')]
    public function testDirectoryInsteadOfFile(): void
    {
        self::assertSame('unreadable', (new TrashPurgeSwitch($this->dir))->owner());
    }

    #[TestDox('SC-TRASH-012 — chemin vide : unreadable')]
    public function testEmptyPath(): void
    {
        self::assertSame('unreadable', (new TrashPurgeSwitch(''))->owner());
    }

    #[TestDox('SC-TRASH-012 — relu à chaque appel : le changement du fichier est vu sans redémarrage, retour arrière compris')]
    public function testReadAtEveryCall(): void
    {
        $path = $this->file(self::line('api')."\n");
        $switch = new TrashPurgeSwitch($path);
        self::assertSame('api', $switch->owner());
        file_put_contents($path, self::line('board')."\n");
        self::assertSame('board', $switch->owner());
        file_put_contents($path, self::line('none')."\n");
        self::assertSame('none', $switch->owner());
        unlink($path);
        self::assertSame('unreadable', $switch->owner());
        file_put_contents($path, self::line('api')."\n");
        self::assertSame('api', $switch->owner());
    }

    #[TestDox('SC-TRASH-012 — le fichier par défaut est /run/taskora-switches/upstreams.conf')]
    public function testDefaultFile(): void
    {
        self::assertSame('/run/taskora-switches/upstreams.conf', TrashPurgeSwitch::DEFAULT_FILE);
        // sans fichier à cet emplacement dans le conteneur de test : illisible, jamais une exception
        if (!is_file(TrashPurgeSwitch::DEFAULT_FILE)) {
            self::assertSame('unreadable', (new TrashPurgeSwitch())->owner());
        }
    }
}

<?php

namespace App\Tests\Service;

use App\Service\Trash;
use App\Service\TrashPurgeSwitch;
use App\Tests\Support\ApiTestCase;
use Doctrine\DBAL\Connection;
use Doctrine\DBAL\DriverManager;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;
use PHPUnit\Framework\MockObject\MockObject;
use Symfony\Bundle\FrameworkBundle\Console\Application;
use Symfony\Component\Console\Tester\CommandTester;

/**
 * SC-TRASH-012 (T5, B-ADR-17 point 8) — la passe de purge de Symfony et ses commandes :
 * `app:trash:purge-pass` (une ligne de journal par passe : exécutée, sautée ou en échec ; option
 * `--status` sans rien purger) et `app:trash:purge` (prend le même verrou nommé, refus explicite
 * code 1 s'il est tenu). Passe jouée seulement si TRASH_PURGE_ENABLED ≠ off ET interrupteur = api,
 * sous le verrou nommé MariaDB `taskora.trash-purge` (vrai verrou, tenu par une seconde connexion),
 * avec relecture de l'interrupteur après la prise du verrou ; verrou libéré dans tous les cas.
 * Trash est remplacé par un double (aucun fichier, aucune suppression réelle) ; secrets factices.
 */
final class TrashPurgePassTest extends ApiTestCase
{
    private const LOCK = 'taskora.trash-purge';
    private const OWNER = 'TRASH_PURGE_SWITCH_FILE';
    private const ENABLED = 'TRASH_PURGE_ENABLED';

    private string $dir;
    private string $file;
    private ?Connection $other = null;
    /** @var array<string, ?string> */
    private array $envBefore = [];

    protected function setUp(): void
    {
        foreach ([self::OWNER, self::ENABLED] as $name) {
            $this->envBefore[$name] = $_SERVER[$name] ?? null;
        }
        $this->dir = sys_get_temp_dir().'/t5-pass-'.bin2hex(random_bytes(6));
        mkdir($this->dir, 0700, true);
        $this->file = $this->dir.'/upstreams.conf';
        parent::setUp();
    }

    protected function tearDown(): void
    {
        $this->other?->close();
        $this->other = null;
        foreach ($this->envBefore as $name => $value) {
            self::putEnv($name, $value);
        }
        foreach (glob($this->dir.'/*') ?: [] as $f) {
            @unlink($f);
        }
        @rmdir($this->dir);
        parent::tearDown();
    }

    private static function putEnv(string $name, ?string $value): void
    {
        if (null === $value) {
            unset($_SERVER[$name], $_ENV[$name]);
            putenv($name);
        } else {
            $_SERVER[$name] = $_ENV[$name] = $value;
            putenv($name.'='.$value);
        }
    }

    /** Pose l'interrupteur (fichier) et l'autorisation locale, puis redémarre le noyau avec un double de Trash. */
    private function configure(?string $owner, ?string $enabled = 'on', ?Trash $trash = null): Trash&MockObject
    {
        if (null === $owner) {
            @unlink($this->file);
        } else {
            file_put_contents($this->file, '' === $owner ? '' : 'map "" $trash_purge_owner { default "'.$owner.'"; }'."\n");
        }
        self::putEnv(self::OWNER, $this->file);
        self::putEnv(self::ENABLED, $enabled);
        $this->boot();
        $double = $trash ?? $this->createMock(Trash::class);
        static::getContainer()->set(Trash::class, $double);

        return $double;
    }

    private function otherConnection(): Connection
    {
        return $this->other ??= DriverManager::getConnection($this->em->getConnection()->getParams());
    }

    private function holdLock(): void
    {
        self::assertSame(1, (int) $this->otherConnection()->fetchOne('SELECT GET_LOCK(?, 0)', [self::LOCK]), 'verrou pris par la seconde connexion');
    }

    private function lockIsFree(): bool
    {
        $free = 1 === (int) $this->otherConnection()->fetchOne('SELECT GET_LOCK(?, 0)', [self::LOCK]);
        if ($free) {
            $this->otherConnection()->fetchOne('SELECT RELEASE_LOCK(?)', [self::LOCK]);
        }

        return $free;
    }

    private function command(string $name): CommandTester
    {
        $application = new Application(static::$kernel);

        return new CommandTester($application->find($name));
    }

    /** @return array{0: int, 1: string} code de sortie et sortie texte */
    private function pass(array $input = []): array
    {
        $tester = $this->command('app:trash:purge-pass');
        $code = $tester->execute($input + ['--no-interaction' => true]);

        return [$code, $tester->getDisplay()];
    }

    private static function assertLine(string $pattern, string $display): void
    {
        self::assertMatchesRegularExpression('/^'.$pattern.'$/m', $display, $display);
    }

    // ------------------------------------------------------------------ passe exécutée

    #[TestDox('SC-TRASH-012 — actif (autorisation ≠ off, interrupteur = api) : Trash::purgeExpired une fois, ligne « executed » avec les nombres, verrou libéré')]
    public function testExecuted(): void
    {
        $trash = $this->configure('api');
        $trash->expects(self::once())->method('purgeExpired')->willReturn(['boards' => 1, 'lists' => 2, 'cards' => 3]);
        [$code, $display] = $this->pass();
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge pass side=api outcome=executed boards=1 lists=2 cards=3 durationMs=\d+', $display);
        self::assertTrue($this->lockIsFree(), 'RELEASE_LOCK après la passe');
    }

    #[TestDox('SC-TRASH-012 — TRASH_PURGE_ENABLED absent ou « on » : la passe est jouée (seul « off » désactive)')]
    public function testEnabledByDefault(): void
    {
        foreach ([null, 'on'] as $enabled) {
            $trash = $this->configure('api', $enabled);
            $trash->expects(self::once())->method('purgeExpired')->willReturn(['boards' => 0, 'lists' => 0, 'cards' => 0]);
            [, $display] = $this->pass();
            self::assertLine('trash-purge pass side=api outcome=executed boards=0 lists=0 cards=0 durationMs=\d+', $display);
        }
    }

    // ------------------------------------------------------------------ passe sautée

    #[TestDox('SC-TRASH-012 — TRASH_PURGE_ENABLED=off : sautée « disabled », aucune purge, aucun verrou pris')]
    public function testDisabled(): void
    {
        $trash = $this->configure('api', 'off');
        $trash->expects(self::never())->method('purgeExpired');
        $this->holdLock(); // même avec le verrou tenu ailleurs, la raison reste « disabled » (vérifiée en premier)
        [$code, $display] = $this->pass();
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge pass side=api outcome=skipped reason=disabled owner=api', $display);
    }

    /** @return iterable<string, array{0: ?string, 1: string, 2: string}> propriétaire du fichier, raison, owner journalisé */
    public static function inactiveSwitches(): iterable
    {
        yield 'interrupteur = board' => ['board', 'switch-off', 'board'];
        yield 'interrupteur = none' => ['none', 'switch-off', 'none'];
        yield 'fichier absent' => [null, 'switch-unreadable', 'unreadable'];
        yield 'fichier vide' => ['', 'switch-unreadable', 'unreadable'];
        yield 'valeur inconnue' => ['autre', 'switch-unreadable', 'unreadable'];
    }

    #[DataProvider('inactiveSwitches')]
    #[TestDox('SC-TRASH-012 — interrupteur ≠ api ou illisible : sautée, aucune purge ; jamais deux purges actives')]
    public function testSwitchNotApi(?string $owner, string $reason, string $logged): void
    {
        $trash = $this->configure($owner);
        $trash->expects(self::never())->method('purgeExpired');
        [$code, $display] = $this->pass();
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge pass side=api outcome=skipped reason='.$reason.' owner='.$logged, $display);
        self::assertTrue($this->lockIsFree());
    }

    #[TestDox('SC-TRASH-012 — verrou nommé tenu par une autre connexion (board-service) : sautée « global-lock », aucune purge ; libre ensuite, la passe est jouée')]
    public function testGlobalLockHeld(): void
    {
        $trash = $this->configure('api');
        $trash->expects(self::once())->method('purgeExpired')->willReturn(['boards' => 0, 'lists' => 0, 'cards' => 0]);
        $this->holdLock();
        [$code, $display] = $this->pass();
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge pass side=api outcome=skipped reason=global-lock owner=api', $display);
        $this->otherConnection()->fetchOne('SELECT RELEASE_LOCK(?)', [self::LOCK]);
        [, $display] = $this->pass();
        self::assertLine('trash-purge pass side=api outcome=executed boards=0 lists=0 cards=0 durationMs=\d+', $display);
    }

    /** Vrai tant que le verrou nommé est tenu par une connexion (observé depuis la seconde connexion). */
    private function lockIsHeldByAPass(): bool
    {
        return null !== $this->otherConnection()->fetchOne('SELECT IS_USED_LOCK(?)', [self::LOCK]);
    }

    #[TestDox('SC-TRASH-012 — l\'interrupteur est relu après la prise du verrou : passé à board entre-temps → sautée « switch-off », aucune purge, verrou libéré')]
    public function testSwitchReReadAfterLock(): void
    {
        $trash = $this->configure('api');
        $trash->expects(self::never())->method('purgeExpired');
        // L'autre côté bascule « pendant » la prise du verrou : l'interrupteur répond api tant que le
        // verrou n'est pas tenu, board dès qu'il l'est. Seule une relecture après le verrou le voit.
        $switch = $this->createMock(TrashPurgeSwitch::class);
        $switch->method('owner')->willReturnCallback(fn (): string => $this->lockIsHeldByAPass() ? 'board' : 'api');
        static::getContainer()->set(TrashPurgeSwitch::class, $switch);
        [$code, $display] = $this->pass();
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge pass side=api outcome=skipped reason=switch-off owner=board', $display);
        self::assertTrue($this->lockIsFree());
    }

    #[TestDox('SC-TRASH-012 — la purge s\'exécute sous le verrou nommé (tenu pendant Trash::purgeExpired)')]
    public function testPurgeRunsUnderTheLock(): void
    {
        $trash = $this->configure('api');
        $heldDuringPurge = null;
        $trash->expects(self::once())->method('purgeExpired')->willReturnCallback(function () use (&$heldDuringPurge): array {
            $heldDuringPurge = $this->lockIsHeldByAPass();

            return ['boards' => 0, 'lists' => 0, 'cards' => 0];
        });
        $this->pass();
        self::assertTrue($heldDuringPurge, 'verrou tenu pendant la purge');
        self::assertTrue($this->lockIsFree(), 'verrou libéré après');
    }

    // ------------------------------------------------------------------ échec

    #[TestDox('SC-TRASH-012 — erreur de Trash : ligne « failed » avec le nom court de la classe seulement (jamais le message), verrou libéré')]
    public function testFailure(): void
    {
        $trash = $this->configure('api');
        $trash->method('purgeExpired')->willThrowException(new \DomainException('secret-de-test 2026/12/clé-sensible'));
        [, $display] = $this->pass();
        self::assertLine('trash-purge pass side=api outcome=failed error=DomainException', $display);
        self::assertStringNotContainsString('secret-de-test', $display);
        self::assertStringNotContainsString('2026/12/', $display);
        self::assertTrue($this->lockIsFree(), 'RELEASE_LOCK dans un finally');
    }

    // ------------------------------------------------------------------ --status

    /** @return iterable<string, array{0: ?string, 1: ?string, 2: string, 3: string, 4: string}> */
    public static function statuses(): iterable
    {
        yield 'api, autorisée' => ['api', 'on', 'on', 'api', 'yes'];
        yield 'api, autorisation absente' => ['api', null, 'on', 'api', 'yes'];
        yield 'api, désactivée' => ['api', 'off', 'off', 'api', 'no'];
        yield 'board, autorisée' => ['board', 'on', 'on', 'board', 'no'];
        yield 'none, autorisée' => ['none', 'on', 'on', 'none', 'no'];
        yield 'fichier absent' => [null, 'on', 'on', 'unreadable', 'no'];
        yield 'fichier non conforme' => ['autre', 'on', 'on', 'unreadable', 'no'];
    }

    #[DataProvider('statuses')]
    #[TestDox('SC-TRASH-012 — --status : ligne « switch » (enabled, owner, active), rien n\'est purgé')]
    public function testStatus(?string $owner, ?string $enabled, string $on, string $logged, string $active): void
    {
        $trash = $this->configure($owner, $enabled);
        $trash->expects(self::never())->method('purgeExpired');
        $this->holdLock(); // un verrou tenu ailleurs ne change rien à l'état affiché
        [$code, $display] = $this->pass(['--status' => true]);
        self::assertSame(0, $code, $display);
        self::assertLine('trash-purge switch side=api enabled='.$on.' owner='.$logged.' active='.$active, $display);
        self::assertStringNotContainsString('trash-purge pass', $display);
    }

    // ------------------------------------------------------------------ app:trash:purge (existante)

    #[TestDox('SC-TRASH-012 — app:trash:purge existante : verrou nommé tenu → refus explicite, code 1, aucune purge')]
    public function testLegacyCommandRefusesWhenLockHeld(): void
    {
        $trash = $this->configure('api');
        $trash->expects(self::never())->method('purgeExpired');
        $this->holdLock();
        $tester = $this->command('app:trash:purge');
        $code = $tester->execute(['--no-interaction' => true]);
        self::assertSame(1, $code, $tester->getDisplay());
        self::assertNotSame('', trim($tester->getDisplay()), 'refus explicite, pas silencieux');
    }

    #[TestDox('SC-TRASH-012 — app:trash:purge existante : verrou libre → purge sous le même verrou nommé, code 0, verrou libéré ensuite')]
    public function testLegacyCommandTakesAndReleasesTheLock(): void
    {
        $trash = $this->configure('api');
        $heldDuringPurge = null;
        $trash->expects(self::once())->method('purgeExpired')->willReturnCallback(function () use (&$heldDuringPurge): array {
            $heldDuringPurge = $this->lockIsHeldByAPass();

            return ['boards' => 0, 'lists' => 0, 'cards' => 0];
        });
        $tester = $this->command('app:trash:purge');
        $code = $tester->execute(['--no-interaction' => true]);
        self::assertSame(0, $code, $tester->getDisplay());
        self::assertTrue($heldDuringPurge, 'la commande existante tient le même verrou nommé');
        self::assertTrue($this->lockIsFree());
    }
}

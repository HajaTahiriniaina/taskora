<?php

namespace App\Tests\Docker;

use PHPUnit\Framework\Attributes\TestDox;
use PHPUnit\Framework\TestCase;

/**
 * SC-TRASH-012 (T5, B-ADR-17 point 8) — la boucle de la purge planifiée du conteneur api,
 * `backend/docker/trash-purge-loop.sh`, exécutée pour de vrai avec un `php` factice en tête du PATH
 * (il note l'heure et ses arguments, puis affiche une ligne reconnaissable) et un rythme de
 * quelques secondes (TRASH_PURGE_TICK_SECONDS, TRASH_PURGE_FIRST_DELAY_SECONDS,
 * TRASH_PURGE_INTERVAL_SECONDS ; l'interrupteur est le fichier TRASH_PURGE_SWITCH_FILE). Contrôle
 * au démarrage (--status), première passe un délai après le démarrage puis après chaque activation
 * (pas depuis le démarrage), passes à l'intervalle, changement d'état visible, sortie du `php` non
 * jetée (pas de /dev/null). Le script est un processus réel : l'attente se fait par interrogation
 * bornée du journal du `php` factice (aucune pause fixe avant une assertion). Aucune base, aucun
 * réseau.
 */
final class TrashPurgeLoopScriptTest extends TestCase
{
    private const SCRIPT = __DIR__.'/../../docker/trash-purge-loop.sh';
    private const ENTRYPOINT = __DIR__.'/../../docker/entrypoint.sh';
    // Numéros de signaux littéraux : la constante SIGTERM n'existe qu'avec l'extension pcntl,
    // absente de l'image api.
    private const SIGNAL_TERM = 15;
    private const SIGNAL_KILL = 9;
    private const TICK = 1;
    private const FIRST_DELAY = 3;
    // marge de tolérance sous charge (machine partagée) : n'affecte que les bornes hautes et les attentes
    private const LOAD_SLACK = 8.0;
    private const LOAD_WAIT = 25.0;

    private string $dir;
    private string $log;
    private string $switch;
    /** @var resource|null */
    private $proc = null;
    /** @var resource[] */
    private array $pipes = [];
    private float $startedAt = 0.0;
    private string $stdout = '';

    protected function setUp(): void
    {
        $this->dir = sys_get_temp_dir().'/t5-loop-'.bin2hex(random_bytes(6));
        mkdir($this->dir.'/bin', 0700, true);
        $this->log = $this->dir.'/php.log';
        $this->switch = $this->dir.'/upstreams.conf';
        touch($this->log);
        file_put_contents(
            $this->dir.'/bin/php',
            "#!/bin/bash\nts=\"\$EPOCHREALTIME\"\necho \"\${ts/,/.} \$*\" >> \"\$T5_FAKE_LOG\"\necho \"FAKE-PHP \$*\"\nexit 0\n"
        );
        chmod($this->dir.'/bin/php', 0700);
    }

    protected function tearDown(): void
    {
        $this->stop();
        foreach (array_merge(glob($this->dir.'/bin/*') ?: [], glob($this->dir.'/*') ?: []) as $f) {
            is_file($f) ? @unlink($f) : null;
        }
        @rmdir($this->dir.'/bin');
        @rmdir($this->dir);
    }

    private function setSwitch(?string $owner): void
    {
        if (null === $owner) {
            @unlink($this->switch);

            return;
        }
        $tmp = $this->switch.'.tmp';
        file_put_contents($tmp, "map \"\" \$board_t1_upstream { default \"api:80\"; }\nmap \"\" \$trash_purge_owner { default \"{$owner}\"; }\n");
        rename($tmp, $this->switch);
    }

    /** Lance le script avec le rythme de test ; $interval grand pour ne mesurer que le premier passage. */
    private function start(int $interval, ?string $owner): void
    {
        self::assertFileExists(self::SCRIPT, 'backend/docker/trash-purge-loop.sh');
        $this->setSwitch($owner);
        $env = [
            'PATH' => $this->dir.'/bin:'.getenv('PATH'),
            'T5_FAKE_LOG' => $this->log,
            'TRASH_PURGE_SWITCH_FILE' => $this->switch,
            'TRASH_PURGE_TICK_SECONDS' => (string) self::TICK,
            'TRASH_PURGE_FIRST_DELAY_SECONDS' => (string) self::FIRST_DELAY,
            'TRASH_PURGE_INTERVAL_SECONDS' => (string) $interval,
            'TRASH_PURGE_ENABLED' => 'on',
            'HOME' => $this->dir,
        ];
        $this->startedAt = microtime(true);
        $this->proc = proc_open(['bash', self::SCRIPT], [1 => ['pipe', 'w'], 2 => ['pipe', 'w']], $this->pipes, $this->dir, $env);
        self::assertIsResource($this->proc);
        stream_set_blocking($this->pipes[1], false);
        stream_set_blocking($this->pipes[2], false);
    }

    private function stop(): void
    {
        if (null === $this->proc) {
            return;
        }
        $this->drain();
        $status = proc_get_status($this->proc);
        if ($status['running']) {
            // le script et ses éventuels sous-processus (sleep) : on termine tout le groupe visible
            @exec('pkill -TERM -P '.(int) $status['pid'].' 2>/dev/null');
            proc_terminate($this->proc, self::SIGNAL_TERM);
            $deadline = microtime(true) + 3;
            while (microtime(true) < $deadline && proc_get_status($this->proc)['running']) {
                usleep(50_000);
            }
            if (proc_get_status($this->proc)['running']) {
                proc_terminate($this->proc, self::SIGNAL_KILL);
            }
        }
        foreach ($this->pipes as $p) {
            @fclose($p);
        }
        @proc_close($this->proc);
        $this->proc = null;
    }

    private function drain(): void
    {
        foreach ([1, 2] as $i) {
            if (isset($this->pipes[$i]) && is_resource($this->pipes[$i])) {
                $this->stdout .= (string) stream_get_contents($this->pipes[$i]);
            }
        }
    }

    private function alive(): bool
    {
        return null !== $this->proc && proc_get_status($this->proc)['running'];
    }

    /** @return list<array{at: float, args: string}> appels du `php` factice, heure en secondes (EPOCHREALTIME de bash) */
    private function calls(): array
    {
        $out = [];
        foreach (file($this->log, FILE_IGNORE_NEW_LINES | FILE_SKIP_EMPTY_LINES) ?: [] as $line) {
            [$at, $args] = array_pad(explode(' ', $line, 2), 2, '');
            $out[] = ['at' => (float) $at, 'args' => $args];
        }

        return $out;
    }

    /** @return list<float> heures des appels dont les arguments contiennent $needle (à partir de $since) */
    private function times(string $needle, float $since = 0.0): array
    {
        $out = [];
        foreach ($this->calls() as $c) {
            if (str_contains($c['args'], $needle) && $c['at'] >= $since) {
                $out[] = $c['at'];
            }
        }

        return $out;
    }

    /** Interroge jusqu'à ce que $condition soit vraie ou que $timeout secondes passent. */
    private function waitUntil(callable $condition, float $timeout): bool
    {
        $deadline = microtime(true) + $timeout;
        do {
            if ($condition()) {
                return true;
            }
            usleep(50_000);
        } while (microtime(true) < $deadline);

        return (bool) $condition();
    }

    // ------------------------------------------------------------------ démarrage

    #[TestDox('SC-TRASH-012 — au démarrage : contrôle « app:trash:purge-pass --status » avant toute passe')]
    public function testStartupStatusCheck(): void
    {
        $this->start(100, 'api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->times('--status'), self::LOAD_WAIT), 'aucun appel --status au démarrage');
        $first = $this->calls()[0];
        self::assertStringContainsString('app:trash:purge-pass', $first['args']);
        self::assertStringContainsString('--status', $first['args']);
        // ordre, pas durée : sous charge le démarrage peut dépasser FIRST_DELAY, la précédence reste vraie
        self::assertSame([], $this->passes(), 'aucune passe ne précède le contrôle (le premier appel est --status)');
    }

    #[TestDox('SC-TRASH-012 — actif au démarrage : première passe un délai (FIRST_DELAY) après le démarrage, pas avant ; appel exact « php bin/console app:trash:purge-pass --no-interaction »')]
    public function testFirstPassAfterStartupDelay(): void
    {
        $this->start(100, 'api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes(), self::LOAD_WAIT), 'aucune passe');
        $first = $this->passes()[0];
        // référence = appel --status du script lui-même (même processus, pas l'horloge du test, sensible à la charge) ;
        // le script compte en secondes entières : une passe peut partir jusqu'à 1 s avant le délai exact
        $statusAt = $this->times('--status')[0];
        $elapsed = $first - $statusAt;
        self::assertGreaterThanOrEqual(self::FIRST_DELAY - 1.0, $elapsed, 'première passe trop tôt');
        self::assertLessThanOrEqual(self::FIRST_DELAY + self::TICK + self::LOAD_SLACK, $elapsed, 'première passe trop tard');
        $args = array_values(array_filter($this->calls(), fn ($c) => str_contains($c['args'], 'purge-pass') && !str_contains($c['args'], '--status')));
        self::assertSame('bin/console app:trash:purge-pass --no-interaction', $args[0]['args']);
    }

    /** @return list<float> heures des passes (appels sans --status) */
    private function passes(float $since = 0.0): array
    {
        $out = [];
        foreach ($this->calls() as $c) {
            if (str_contains($c['args'], 'purge-pass') && !str_contains($c['args'], '--status') && $c['at'] >= $since) {
                $out[] = $c['at'];
            }
        }

        return $out;
    }

    #[TestDox('SC-TRASH-012 — passes suivantes à l\'intervalle (INTERVAL) de la précédente, au tic près')]
    public function testPassesAtInterval(): void
    {
        $interval = 4;
        $this->start($interval, 'api');
        self::assertTrue($this->waitUntil(fn () => count($this->passes()) >= 3, self::LOAD_WAIT + 2 * $interval), 'moins de trois passes');
        $p = $this->passes();
        foreach ([1, 2] as $i) {
            $gap = $p[$i] - $p[$i - 1];
            // secondes entières côté script : jusqu'à 1 s d'avance possible, jamais plus
            self::assertGreaterThanOrEqual($interval - 1.0, $gap, "passe $i trop tôt");
            self::assertLessThanOrEqual($interval + self::TICK + self::LOAD_SLACK, $gap, "passe $i trop tard");
        }
    }

    // ------------------------------------------------------------------ activation

    #[TestDox('SC-TRASH-012 — activation en cours de route : première passe FIRST_DELAY après l\'activation (pas depuis le démarrage)')]
    public function testFirstPassCountsFromActivation(): void
    {
        $this->start(100, 'board');
        // on laisse passer le délai depuis le démarrage : une boucle qui le compterait depuis là passerait aussitôt
        self::assertTrue($this->waitUntil(fn () => microtime(true) - $this->startedAt > self::FIRST_DELAY + 1.5, self::FIRST_DELAY + 4.0));
        // relevé avant l'écriture : le script ne peut voir l'activation qu'après, l'écart mesuré n'est donc que majoré
        $activatedAt = microtime(true);
        $this->setSwitch('api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes($activatedAt), self::LOAD_WAIT), 'aucune passe après l\'activation');
        $elapsed = $this->passes($activatedAt)[0] - $activatedAt;
        self::assertGreaterThanOrEqual(self::FIRST_DELAY - 1.0, $elapsed, 'passe trop tôt après l\'activation');
        self::assertLessThanOrEqual(self::FIRST_DELAY + self::TICK + self::LOAD_SLACK, $elapsed, 'passe trop tard après l\'activation');
    }

    #[TestDox('SC-TRASH-012 — réactivation après une désactivation : le délai repart de la réactivation')]
    public function testFirstPassCountsFromReactivation(): void
    {
        $this->start(100, 'api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes(), self::LOAD_WAIT));
        $statusCalls = count($this->times('--status'));
        $this->setSwitch('board');
        // la désactivation est prise en compte quand le script l'a signalée (nouvel appel --status), pas après une durée fixe
        self::assertTrue($this->waitUntil(fn () => count($this->times('--status')) > $statusCalls, self::LOAD_WAIT), 'désactivation non vue');
        $reactivatedAt = microtime(true);
        $this->setSwitch('api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes($reactivatedAt), self::LOAD_WAIT), 'aucune passe après la réactivation');
        self::assertGreaterThanOrEqual(self::FIRST_DELAY - 1.0, $this->passes($reactivatedAt)[0] - $reactivatedAt);
    }

    // ------------------------------------------------------------------ état visible

    #[TestDox('SC-TRASH-012 — changement d\'état : une ligne « trash-purge switch side=api » (écrite par le script ou par --status) à chaque changement')]
    public function testStateChangeIsVisible(): void
    {
        $this->start(100, 'board');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->times('--status'), 4.0));
        $visible = function (): int {
            $this->drain();

            return count($this->times('--status')) + preg_match_all('/^trash-purge switch side=api /m', $this->stdout);
        };
        $before = $visible();
        $this->setSwitch('api');
        self::assertTrue($this->waitUntil(fn () => $visible() > $before, self::TICK + 3.0), 'activation non signalée');
        $mid = $visible();
        $this->setSwitch('none');
        self::assertTrue($this->waitUntil(fn () => $visible() > $mid, self::TICK + 3.0), 'désactivation non signalée');
    }

    #[TestDox('SC-TRASH-012 — aucun changement d\'état : pas de ligne de changement répétée à chaque tic')]
    public function testNoStateLineWhenNothingChanges(): void
    {
        $this->start(100, 'board');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->times('--status'), 4.0));
        $count = count($this->times('--status'));
        $until = microtime(true) + 3.5 * self::TICK;
        $this->waitUntil(fn () => microtime(true) > $until, 5.0);
        $this->drain();
        self::assertSame($count, count($this->times('--status')), '--status n\'est appelé qu\'au démarrage et aux changements');
        self::assertLessThanOrEqual(1, preg_match_all('/^trash-purge switch side=api /m', $this->stdout), 'ligne de changement répétée');
        self::assertTrue($this->alive());
    }

    #[TestDox('SC-TRASH-012 — la sortie de « php … purge-pass » n\'est pas jetée : elle atteint la sortie du script (journal du conteneur)')]
    public function testPassOutputIsNotDiscarded(): void
    {
        $this->start(100, 'api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes(), self::FIRST_DELAY + self::TICK + 3.0));
        $this->waitUntil(function (): bool {
            $this->drain();

            return str_contains($this->stdout, 'FAKE-PHP bin/console app:trash:purge-pass --no-interaction');
        }, 2.0);
        self::assertStringContainsString('FAKE-PHP bin/console app:trash:purge-pass --no-interaction', $this->stdout);
    }

    #[TestDox('SC-TRASH-012 — interrupteur illisible (fichier absent) : la boucle reste vivante, sans erreur fatale')]
    public function testMissingSwitchFileKeepsLoopAlive(): void
    {
        $this->start(100, null);
        $until = microtime(true) + self::FIRST_DELAY + 2 * self::TICK;
        $this->waitUntil(fn () => microtime(true) > $until, self::FIRST_DELAY + 5.0);
        self::assertTrue($this->alive(), 'le script s\'est arrêté');
        $this->setSwitch('api');
        self::assertTrue($this->waitUntil(fn () => [] !== $this->passes(), self::FIRST_DELAY + self::TICK + 4.0), 'la boucle ne reprend pas quand le fichier apparaît');
    }

    // ------------------------------------------------------------------ défauts et lancement

    #[TestDox('SC-TRASH-012 — le script porte les rythmes par défaut (60 s, 300 s, 21 600 s) et lit TRASH_PURGE_SWITCH_FILE')]
    public function testScriptDefaults(): void
    {
        self::assertFileExists(self::SCRIPT);
        $source = (string) file_get_contents(self::SCRIPT);
        foreach (['TRASH_PURGE_TICK_SECONDS', 'TRASH_PURGE_FIRST_DELAY_SECONDS', 'TRASH_PURGE_INTERVAL_SECONDS', 'TRASH_PURGE_SWITCH_FILE'] as $name) {
            self::assertStringContainsString($name, $source);
        }
        self::assertMatchesRegularExpression('/\b60\b/', $source);
        self::assertMatchesRegularExpression('/\b300\b/', $source);
        self::assertMatchesRegularExpression('/\b21600\b/', $source);
        self::assertStringNotContainsString('/dev/null', $source, 'la sortie des passes ne doit pas être jetée');
        self::assertStringContainsString('upstreams.conf', $source, 'chemin par défaut /run/taskora-switches/upstreams.conf');
    }

    #[TestDox('SC-TRASH-012 — entrypoint.sh lance la nouvelle boucle en arrière-plan à la place de l\'ancienne (app:trash:purge sous /dev/null)')]
    public function testEntrypointStartsTheLoop(): void
    {
        $entry = (string) file_get_contents(self::ENTRYPOINT);
        self::assertMatchesRegularExpression('#trash-purge-loop\.sh[^\n]*&#', $entry, 'lancée en arrière-plan');
        self::assertStringNotContainsString('app:trash:purge --no-interaction >/dev/null', $entry, 'ancienne boucle retirée');
        self::assertStringNotContainsString('sleep 21300', $entry);
        self::assertFileExists(self::SCRIPT);
    }
}

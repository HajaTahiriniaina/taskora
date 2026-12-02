<?php

namespace App\Tests\Logging;

use App\Entity\Attachment;
use App\Entity\BoardList;
use App\Entity\BoardMember;
use App\Entity\Card;
use App\Entity\User;
use App\Tests\Support\ApiTestCase;
use PHPUnit\Framework\Attributes\TestDox;

/**
 * N1 (SC-BOARD-026 étendu à `api`) — aucune adresse e-mail dans les journaux de Symfony en `prod`.
 *
 * Défaut : en `when@prod`, le gestionnaire `main` (fingers_crossed, action_level error) met en
 * tampon les INFO du canal `security` (« Authenticator successful », jeton
 * JWTPostAuthenticationToken(user=<e-mail>)) et les vide sur stderr quand une exception 4xx est
 * journalisée en erreur (403, 409…).
 *
 * Méthode : chaque requête est traitée par un sous-processus PHP qui démarre le VRAI noyau
 * App\Kernel('prod', debug=false) (tests/Support/prod_kernel_runner.php, config `when@prod`, jamais
 * `when@test`) ; sa sortie stderr (JSON, php://stderr) est capturée telle quelle. Un sous-processus
 * par requête, comme en production (un tampon par requête). Base : la base *_test de ce test.
 *
 * Aucun secret réel : APP_SECRET aléatoire, clés JWT et phrase de passe de l'environnement de test,
 * identifiants S3 factices vers un port fermé.
 */
final class ProdLogsHaveNoEmailTest extends ApiTestCase
{
    private const EMAIL_REGEX = '/[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,}/';
    private const WARNING = 300;
    private const ERROR = 400;

    private string $cacheDir;
    /** @var list<string> */
    private array $emails = [];

    protected function setUp(): void
    {
        parent::setUp();
        $this->cacheDir = sys_get_temp_dir().'/n1-prod-cache-'.bin2hex(random_bytes(6));
        mkdir($this->cacheDir, 0777, true);
    }

    protected function tearDown(): void
    {
        self::removeDir($this->cacheDir);
        parent::tearDown();
    }

    #[TestDox('SC-BOARD-026 N1 : parcours authentifié 400, 403 et 409 en prod, 0 e-mail et 0 ligne security sous WARNING')]
    public function testSc026ProdLogsOfAuthenticatedClientErrorsHaveNoEmail(): void
    {
        $x = $this->distinctUser('X');
        $y = $this->distinctUser('Y');
        $z = $this->distinctUser('Z');
        $own = $this->board($x, 'Tableau de X');            // X propriétaire : 400 et 409
        $own->addMember(new BoardMember($own, $z));
        $other = $this->board($y, 'Tableau de Y');           // X simple membre : 403
        $other->addMember(new BoardMember($other, $x));
        $this->em->flush();
        $token = $this->token($x);

        $stderr = '';
        $expected = [
            '400 titre manquant' => [400, 'POST', '/api/boards', '{}'],
            '403 suppression par un non-propriétaire' => [403, 'DELETE', '/api/boards/'.$other->getId(), null],
            '409 membre déjà présent' => [409, 'POST', '/api/boards/'.$own->getId().'/members', json_encode(['email' => $z->getEmail()])],
        ];
        foreach ($expected as $label => [$status, $method, $uri, $body]) {
            $run = $this->runProd(['mode' => 'request', 'method' => $method, 'uri' => $uri, 'token' => $token, 'body' => $body]);
            self::assertSame('prod', $run['stdout']['env'], $label);
            self::assertFalse($run['stdout']['debug'], $label);
            self::assertSame($status, $run['stdout']['status'], $label.' : statut obtenu');
            $stderr .= $run['stderr'];
        }

        $this->assertNoEmailAndNoLowSecurityLines($stderr);
    }

    #[TestDox('SC-BOARD-026 N1 : une 500 authentifiée vide toujours le tampon (diagnostic conservé), 0 e-mail')]
    public function testSc026ProdLogsOfServerErrorFlushBufferWithoutEmail(): void
    {
        $x = $this->distinctUser('X');
        $b = $this->board($x, 'Tableau de X');
        $list = new BoardList($b, 'À faire', 0);
        $card = new Card($list, 'Carte', 0, $x, 1);
        $attachment = new Attachment($card, $x, 'plan.pdf', 'uploads/test/plan.pdf', 'application/pdf', 10);
        foreach ([$list, $card, $attachment] as $o) {
            $this->em->persist($o);
        }
        $this->em->flush();

        // Stockage objet injoignable pour ce seul processus (port fermé) : l'utilisateur est authentifié,
        // la lecture de la pièce jointe échoue, c'est une vraie 500 sans code de production conditionné.
        $run = $this->runProd(
            ['mode' => 'request', 'method' => 'GET', 'uri' => '/api/attachments/'.$attachment->getId().'/content', 'token' => $this->token($x)],
            [
                'STORAGE_DRIVER' => 's3',
                'AWS_S3_BUCKET' => 'n1-test',
                'AWS_S3_REGION' => 'eu-west-1',
                'AWS_S3_ENDPOINT' => 'http://127.0.0.1:1',
                'AWS_ACCESS_KEY_ID' => 'test-key',
                'AWS_SECRET_ACCESS_KEY' => 'test-secret',
            ],
        );
        self::assertSame('prod', $run['stdout']['env']);
        self::assertSame(500, $run['stdout']['status']);

        $lines = $this->jsonLines($run['stderr']);
        $levels = static fn (array $l): int => (int) ($l['level'] ?? 0);
        self::assertNotEmpty(
            array_filter($lines, static fn (array $l) => $levels($l) >= self::ERROR),
            'la ligne ERROR/CRITICAL de l’exception 500 doit être journalisée',
        );
        self::assertNotEmpty(
            array_filter($lines, static fn (array $l) => 'request' === ($l['channel'] ?? null) && $levels($l) < self::ERROR),
            'le tampon doit être vidé : au moins une ligne sous ERROR du canal `request`',
        );

        $this->assertNoEmailAndNoLowSecurityLines($run['stderr']);
    }

    #[TestDox('SC-BOARD-026 N1 : en prod, le canal security reste journalisé à partir de WARNING seulement (gestionnaire dédié)')]
    public function testSc026ProdSecurityChannelLogsWarningAndAboveOnly(): void
    {
        // Sonde sur le logger du canal `security` du conteneur prod compilé (alias public ajouté par le script).
        $run = $this->runProd(['mode' => 'probe']);
        self::assertSame('prod', $run['stdout']['env']);
        self::assertSame('done', $run['stdout']['probe'], 'le conteneur prod doit exposer un logger du canal security');

        $security = array_values(array_filter($this->jsonLines($run['stderr']), static fn (array $l) => 'security' === ($l['channel'] ?? null)));
        $messages = array_column($security, 'message');
        self::assertContains('n1-probe-warning', $messages, 'un WARNING du canal security doit être journalisé hors tampon');
        self::assertNotContains('n1-probe-info', $messages, 'un INFO du canal security ne doit pas être journalisé');
        foreach ($security as $line) {
            self::assertGreaterThanOrEqual(self::WARNING, (int) $line['level']);
        }
        self::assertSame(0, preg_match(self::EMAIL_REGEX, $run['stderr']));
    }

    #[TestDox('SC-BOARD-026 N1 : jeton absent ou falsifié, mauvais mot de passe et compte inconnu renvoient 401 sans e-mail dans les journaux')]
    public function testSc026ProdLogsOfAuthenticationFailuresHaveNoEmail(): void
    {
        $x = $this->distinctUser('X');
        $this->em->flush();
        $unknown = 'n1-inconnu-'.bin2hex(random_bytes(6)).'@example.test';
        $this->emails[] = $unknown;
        $valid = $this->token($x);
        [$header, $payload, $signature] = explode('.', $valid);
        $forged = $header.'.'.$payload.'.'.strrev($signature);

        $stderr = '';
        $cases = [
            'sans jeton' => ['GET', '/api/me', null, null],
            'jeton falsifié' => ['GET', '/api/me', $forged, null],
            'mauvais mot de passe' => ['POST', '/api/auth/login', null, json_encode(['email' => $x->getEmail(), 'password' => 'mauvais-mot-de-passe'])],
            'compte inconnu' => ['POST', '/api/auth/login', null, json_encode(['email' => $unknown, 'password' => 'mauvais-mot-de-passe'])],
        ];
        foreach ($cases as $label => [$method, $uri, $token, $body]) {
            $run = $this->runProd(['mode' => 'request', 'method' => $method, 'uri' => $uri, 'token' => $token, 'body' => $body]);
            self::assertSame('prod', $run['stdout']['env'], $label);
            self::assertSame(401, $run['stdout']['status'], $label.' : statut obtenu');
            $stderr .= $run['stderr'];
        }

        $this->assertNoEmailAndNoLowSecurityLines($stderr);
    }

    private function distinctUser(string $name): User
    {
        $email = 'n1-'.bin2hex(random_bytes(6)).'@example.test';
        $this->emails[] = $email;

        return $this->user($email, $name);
    }

    /** 0 occurrence des e-mails du test, 0 chaîne ressemblant à une adresse, 0 ligne `security` sous WARNING. */
    private function assertNoEmailAndNoLowSecurityLines(string $stderr): void
    {
        // Comptages, jamais le contenu : un échec ne doit pas recopier les e-mails dans la sortie de PHPUnit.
        $distinct = 0;
        foreach ($this->emails as $email) {
            $distinct += substr_count(strtolower($stderr), strtolower($email));
        }
        self::assertSame(0, $distinct, sprintf('%d occurrence(s) d’un e-mail distinctif du test dans les journaux prod', $distinct));
        $found = preg_match_all(self::EMAIL_REGEX, $stderr);
        self::assertSame(0, $found, sprintf('%d chaîne(s) de forme e-mail dans les journaux prod', $found));

        $low = array_filter(
            $this->jsonLines($stderr),
            static fn (array $l) => 'security' === ($l['channel'] ?? null) && (int) ($l['level'] ?? 0) < self::WARNING,
        );
        self::assertCount(0, $low, sprintf('%d ligne(s) du canal security sous WARNING dans les journaux prod', count($low)));
    }

    /** @return list<array<string, mixed>> */
    private function jsonLines(string $stderr): array
    {
        $out = [];
        foreach (preg_split('/\R/', $stderr, -1, PREG_SPLIT_NO_EMPTY) as $line) {
            $decoded = json_decode($line, true);
            if (is_array($decoded)) {
                $out[] = $decoded;
            }
        }

        return $out;
    }

    /**
     * Un sous-processus = une requête sur App\Kernel('prod', false). Environnement hérité, avec
     * APP_ENV=prod, APP_DEBUG=0, APP_SECRET aléatoire et DATABASE_URL vers la base *_test de ce test.
     *
     * @param array<string, mixed>  $spec
     * @param array<string, string> $extraEnv
     *
     * @return array{stdout: array<string, mixed>, stderr: string}
     */
    private function runProd(array $spec, array $extraEnv = []): array
    {
        $params = $this->em->getConnection()->getParams();
        $database = (string) $params['dbname'];
        self::assertStringEndsWith('_test', $database, 'base *_test uniquement');
        $databaseUrl = sprintf(
            'mysql://%s:%s@%s:%d/%s?serverVersion=11.8.2-MariaDB&charset=utf8mb4',
            rawurlencode((string) $params['user']),
            rawurlencode((string) $params['password']),
            $params['host'],
            $params['port'] ?? 3306,
            $database,
        );

        $env = array_merge(getenv(), [
            'APP_ENV' => 'prod',
            'APP_DEBUG' => '0',
            'APP_SECRET' => bin2hex(random_bytes(16)),
            'DATABASE_URL' => $databaseUrl,
            'N1_CACHE_DIR' => $this->cacheDir,
            'N1_SPEC' => json_encode($spec, JSON_THROW_ON_ERROR),
        ], $extraEnv);
        unset($env['SYMFONY_DOTENV_VARS'], $env['SYMFONY_DOTENV_PATH']);

        $out = tempnam(sys_get_temp_dir(), 'n1-out-');
        $err = tempnam(sys_get_temp_dir(), 'n1-err-');
        $process = proc_open(
            [PHP_BINARY, '-d', 'memory_limit=512M', '-d', 'default_socket_timeout=10', __DIR__.'/../Support/prod_kernel_runner.php'],
            [0 => ['file', '/dev/null', 'r'], 1 => ['file', $out, 'w'], 2 => ['file', $err, 'w']],
            $pipes,
            dirname(__DIR__, 2),
            $env,
        );
        self::assertIsResource($process, 'sous-processus PHP non démarré');
        $exit = proc_close($process);
        $stdout = (string) file_get_contents($out);
        $stderr = (string) file_get_contents($err);
        @unlink($out);
        @unlink($err);

        $decoded = json_decode($stdout, true);
        self::assertSame(0, $exit, 'le script prod_kernel_runner.php a échoué (infrastructure), stdout : '.substr($stdout, 0, 300));
        self::assertIsArray($decoded, 'stdout du script illisible : '.substr($stdout, 0, 300));

        return ['stdout' => $decoded, 'stderr' => $stderr];
    }

    private static function removeDir(string $dir): void
    {
        if (!is_dir($dir)) {
            return;
        }
        foreach (new \RecursiveIteratorIterator(new \RecursiveDirectoryIterator($dir, \FilesystemIterator::SKIP_DOTS), \RecursiveIteratorIterator::CHILD_FIRST) as $f) {
            $f->isDir() && !$f->isLink() ? @rmdir($f->getPathname()) : @unlink($f->getPathname());
        }
        @rmdir($dir);
    }
}

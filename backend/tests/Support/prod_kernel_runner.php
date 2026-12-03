<?php

/**
 * Auxiliaire de ProdLogsHaveNoEmailTest (N1, SC-BOARD-026 étendu à `api`) : script CLI lancé dans un
 * sous-processus PHP, jamais inclus par PHPUnit. Il démarre le VRAI noyau en environnement `prod`
 * (App\Kernel, APP_DEBUG=0, sans `when@test`), traite UNE requête puis termine, comme une requête
 * de production : le tampon `fingers_crossed` est vidé ou jeté sur stderr (php://stderr, JSON),
 * que le test capture. stdout ne porte que le résultat : {"env","debug","status"} (ou "probe").
 *
 * Spécification (variable d'environnement N1_SPEC, JSON) :
 *   {"mode":"request","method":"GET","uri":"/api/me","token":"<jwt>"|null,"body":"<json>"|null}
 *   {"mode":"probe"}  journalise un INFO et un WARNING sur le canal `security` du conteneur prod compilé
 * N1_CACHE_DIR : cache du noyau (répertoire temporaire du test, pour ne pas toucher var/cache/prod).
 *
 * Seuls le répertoire de cache et un alias public vers le logger du canal `security` (sonde) diffèrent
 * du noyau d'exploitation ; la configuration monolog, security et framework chargée est celle de `prod`.
 */

use App\Kernel;
use Symfony\Component\DependencyInjection\Compiler\CompilerPassInterface;
use Symfony\Component\DependencyInjection\Compiler\PassConfig;
use Symfony\Component\DependencyInjection\ContainerBuilder;
use Symfony\Component\Dotenv\Dotenv;
use Symfony\Component\HttpFoundation\Request;

require dirname(__DIR__, 2).'/vendor/autoload.php';

ini_set('display_errors', '0');
(new Dotenv())->bootEnv(dirname(__DIR__, 2).'/.env');

$spec = json_decode((string) getenv('N1_SPEC'), true, 512, JSON_THROW_ON_ERROR);
$cache = (string) getenv('N1_CACHE_DIR');
if ('' === $cache) {
    fwrite(STDERR, "N1_CACHE_DIR manquant\n");
    exit(2);
}

final class N1ProdKernel extends Kernel
{
    public function __construct(private readonly string $cacheDir)
    {
        parent::__construct('prod', false);
    }

    public function getCacheDir(): string
    {
        return $this->cacheDir;
    }

    public function getBuildDir(): string
    {
        return $this->cacheDir;
    }

    protected function build(ContainerBuilder $container): void
    {
        parent::build($container);
        $container->addCompilerPass(new class implements CompilerPassInterface {
            public function process(ContainerBuilder $container): void
            {
                if ($container->hasDefinition('monolog.logger.security')) {
                    $container->setAlias('n1.security_logger', 'monolog.logger.security')->setPublic(true);
                }
            }
        }, PassConfig::TYPE_BEFORE_REMOVING);
    }
}

$kernel = new N1ProdKernel($cache);

if ('probe' === $spec['mode']) {
    $kernel->boot();
    $container = $kernel->getContainer();
    if (!$container->has('n1.security_logger')) {
        fwrite(STDOUT, json_encode(['env' => $kernel->getEnvironment(), 'debug' => $kernel->isDebug(), 'probe' => 'no-security-logger']));
        exit(0);
    }
    $logger = $container->get('n1.security_logger');
    $logger->info('n1-probe-info');
    $logger->warning('n1-probe-warning');
    $kernel->shutdown();
    fwrite(STDOUT, json_encode(['env' => $kernel->getEnvironment(), 'debug' => $kernel->isDebug(), 'probe' => 'done']));
    exit(0);
}

$server = ['CONTENT_TYPE' => 'application/json', 'HTTP_ACCEPT' => 'application/json'];
if (!empty($spec['token'])) {
    $server['HTTP_AUTHORIZATION'] = 'Bearer '.$spec['token'];
}
$request = Request::create($spec['uri'], $spec['method'], [], [], [], $server, $spec['body'] ?? null);
$response = $kernel->handle($request);
$kernel->terminate($request, $response);
$status = $response->getStatusCode();
$kernel->shutdown();

fwrite(STDOUT, json_encode(['env' => $kernel->getEnvironment(), 'debug' => $kernel->isDebug(), 'status' => $status]));

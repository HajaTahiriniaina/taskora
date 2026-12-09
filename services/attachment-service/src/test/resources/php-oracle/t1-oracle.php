<?php
/*
 * Oracle PHP de la tranche T1 d'attachment-service (attachment-migration.md §12.5, liste FERMÉE O15, O17, O18, O19).
 *
 * Exécute le VRAI code de Symfony présent dans l'image `api` (/app/src, /app/vendor), sur les entrées de
 * t1-cases.json. Lancé par generate-t1.sh dans un conteneur jetable (`--network none`, `--read-only`, sans variable
 * d'environnement, sans base). Aucune règle n'est recopiée à la main :
 *   O15  Request::create('/uploads/x?'.$qs)->query->getBoolean('download')
 *   O17  (new RedirectResponse($url, 302))->getContent()
 *   O18  BinaryFileResponse::prepare() puis sendContent() capturé, construit comme LocalFileStorage::respond
 *   O19  UrlMatcher sur la route réelle d'AttachmentController, puis RequestAttributeValueResolver (l'implémentation
 *        par défaut de l'ArgumentResolver pour un paramètre de route) sur content(int $id, …)
 * Les fichiers de O18 sont fabriqués dans /tmp (graine fixe : octet i = (31 i + 17 (i >> 8)) mod 256).
 *
 * Usage : php t1-oracle.php <t1-cases.json> <dossier de sortie> <id de l'image> <générateur>
 * Sorties : <sortie>/t1-*.json (déterministes : ni aléa ni date).
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\AttachmentController;
use Symfony\Bundle\FrameworkBundle\Routing\AttributeRouteControllerLoader;
use Symfony\Component\HttpFoundation\BinaryFileResponse;
use Symfony\Component\HttpFoundation\RedirectResponse;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpKernel\Controller\ArgumentResolver\RequestAttributeValueResolver;
use Symfony\Component\HttpKernel\ControllerMetadata\ArgumentMetadataFactory;
use Symfony\Component\Routing\Matcher\CompiledUrlMatcher;
use Symfony\Component\Routing\Matcher\Dumper\CompiledUrlMatcherDumper;
use Symfony\Component\Routing\RequestContext;

if ($argc !== 5) {
    fwrite(STDERR, "usage : php t1-oracle.php <t1-cases.json> <sortie> <id de l'image> <générateur>\n");
    exit(2);
}
[, $casesPath, $outDir, $imageId, $generator] = $argv;
$cases = json_decode(file_get_contents($casesPath), true, 512, JSON_THROW_ON_ERROR);

function enc(mixed $v): mixed
{
    if (is_string($v)) {
        return mb_check_encoding($v, 'UTF-8') ? $v : ['b64' => base64_encode($v)];
    }
    if (is_array($v)) {
        return array_map('enc', $v);
    }
    return $v;
}

$GLOBALS['warnings'] = [];
set_error_handler(function (int $no, string $msg): bool {
    $GLOBALS['warnings'][] = $msg;
    return true;
});

function call(callable $f): array
{
    $GLOBALS['warnings'] = [];
    try {
        $out = ['value' => enc($f())];
    } catch (Throwable $e) {
        $out = ['exception' => get_class($e), 'message' => enc($e->getMessage())];
    }
    if ($GLOBALS['warnings']) {
        $out['warnings'] = enc($GLOBALS['warnings']);
    }
    return $out;
}

// ------------------------------------------------------------------ en-tête (mêmes 12 sources que T0 + vendor lu)

$sources = [
    'src/Service/Uploads.php', 'src/Entity/Attachment.php', 'src/Service/DocumentPreview.php',
    'src/Service/Presenter.php', 'src/Repository/AttachmentRepository.php',
    'src/Controller/AttachmentController.php', 'src/Controller/ApiController.php',
    'src/Controller/UploadController.php', 'src/Storage/S3FileStorage.php', 'src/Storage/LocalFileStorage.php',
    'src/Storage/StorageFactory.php', 'composer.lock',
];
$hashes = [];
foreach ($sources as $s) {
    $hashes[$s] = hash_file('sha256', '/app/' . $s);
}
$vendor = [
    'vendor/symfony/http-foundation/BinaryFileResponse.php', 'vendor/symfony/http-foundation/RedirectResponse.php',
    'vendor/symfony/http-foundation/InputBag.php',
    'vendor/symfony/http-kernel/Controller/ArgumentResolver/RequestAttributeValueResolver.php',
];
$vendorHashes = [];
foreach ($vendor as $s) {
    $vendorHashes[$s] = hash_file('sha256', '/app/' . $s);
}
$lock = json_decode(file_get_contents('/app/composer.lock'), true, 512, JSON_THROW_ON_ERROR);
$versions = [];
foreach ($lock['packages'] as $p) {
    if (in_array($p['name'], ['symfony/http-foundation', 'symfony/http-kernel', 'symfony/routing'], true)) {
        $versions[$p['name']] = $p['version'];
    }
}
$header = [
    'generator' => $generator,
    'image' => $imageId,
    'php' => PHP_VERSION,
    'packages' => $versions,
    'timezone' => date_default_timezone_get(),
    'sources' => $hashes,
    'vendorSources' => $vendorHashes,
    'oracleSha256' => hash_file('sha256', __FILE__),
    'casesSha256' => hash_file('sha256', $casesPath),
];

function write(string $dir, string $file, string $function, array $header, array $results): void
{
    $doc = ['header' => $header + ['function' => $function], 'results' => $results];
    file_put_contents(
        $dir . '/' . $file,
        json_encode($doc, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR) . "\n"
    );
}

// ------------------------------------------------------------------ O15 download

$r = [];
foreach ($cases['Q'] as $qs) {
    $r[] = ['input' => $qs] + call(fn () => Request::create('/uploads/x?' . $qs)->query->getBoolean('download'));
}
write($outDir, 't1-download-flag.json', "O15 Request::create('/uploads/x?'.\$qs)->query->getBoolean('download')", $header, $r);

// ------------------------------------------------------------------ O17 corps d'une redirection

$r = [];
foreach ($cases['L'] as $url) {
    $r[] = ['input' => $url] + call(fn () => (new RedirectResponse($url, 302))->getContent());
}
$long = 'https://cdn.exemple.test/' . str_repeat('a&b\'c"d<e>f', 160) . '?x=1&y=2';
$r[] = ['input' => $long, 'long' => true] + call(fn () => (new RedirectResponse($long, 302))->getContent());
write($outDir, 't1-redirect-body.json', 'O17 (new RedirectResponse($url, 302))->getContent()', $header, $r);

// ------------------------------------------------------------------ O18 BinaryFileResponse

const MTIME = 1796119200; // 2026-12-01 10:00:00 UTC
$mainFile = '/tmp/t1-range-300000.bin';
$bytes = '';
for ($i = 0; $i < 300000; $i++) {
    $bytes .= chr((31 * $i + 17 * ($i >> 8)) & 0xFF);
}
file_put_contents($mainFile, $bytes);
touch($mainFile, MTIME);
$emptyFile = '/tmp/t1-range-empty.bin';
file_put_contents($emptyFile, '');
touch($emptyFile, MTIME);

function localRange(string $path, string $method, ?string $range, ?string $ifRange): array
{
    $response = new BinaryFileResponse($path);
    $response->headers->set('Content-Type', 'image/png');
    $response->setContentDisposition('inline', 'photo.png', 'photo.png');
    $response->setPrivate()->setMaxAge(2592000);
    $server = [];
    if (null !== $range) {
        $server['HTTP_RANGE'] = $range;
    }
    if (null !== $ifRange) {
        $server['HTTP_IF_RANGE'] = '@LAST_MODIFIED' === $ifRange ? (string) $response->headers->get('Last-Modified') : $ifRange;
    }
    $request = Request::create('/uploads/x', $method, [], [], [], $server);
    $response->prepare($request);
    ob_start();
    $response->sendContent();
    $body = (string) ob_get_clean();
    $headers = [];
    foreach ($response->headers->allPreserveCase() as $name => $values) {
        if ('date' === strtolower((string) $name)) {
            continue;
        }
        $headers[strtolower((string) $name)] = implode(', ', $values);
    }
    ksort($headers);
    return ['status' => $response->getStatusCode(), 'headers' => $headers, 'bodySha256' => hash('sha256', $body), 'bodyLength' => strlen($body)];
}

$g = $cases['G'];
$r = [];
foreach ($g['methods'] as $method) {
    foreach ($g['ranges'] as $range) {
        foreach ('GET' === $method ? $g['ifRanges'] : [null] as $ifRange) {
            $r[] = ['file' => 'main', 'size' => 300000, 'method' => $method, 'range' => $range, 'ifRange' => $ifRange]
                + call(fn () => localRange($mainFile, $method, $range, $ifRange));
        }
    }
    foreach ($g['emptyFileRanges'] as $range) {
        $r[] = ['file' => 'empty', 'size' => 0, 'method' => $method, 'range' => $range, 'ifRange' => null]
            + call(fn () => localRange($emptyFile, $method, $range, null));
    }
}
write($outDir, 't1-local-range.json', 'O18 BinaryFileResponse::prepare() + sendContent()', $header + ['mtime' => MTIME, 'size' => 300000], $r);

// ------------------------------------------------------------------ O19 identifiant de /content

$routes = (new AttributeRouteControllerLoader())->load(AttachmentController::class);
$contentRoute = null;
foreach ($routes->all() as $name => $route) {
    if (str_ends_with($route->getPath(), '/attachments/{id}/content')) {
        $contentRoute = $name;
    }
}
$matcher = new CompiledUrlMatcher((new CompiledUrlMatcherDumper($routes))->getCompiledRoutes(), new RequestContext('', 'GET'));
$controller = (new ReflectionClass(AttachmentController::class))->newInstanceWithoutConstructor();
$metadata = (new ArgumentMetadataFactory())->createArgumentMetadata([$controller, 'content']);
$r = [];
foreach ($cases['I'] as $id) {
    $path = '/api/attachments/' . $id . '/content';
    $r[] = ['input' => $id] + call(function () use ($matcher, $path, $metadata, $contentRoute) {
        $match = $matcher->match($path);
        if (($match['_route'] ?? null) !== $contentRoute) {
            throw new LogicException('route inattendue : ' . ($match['_route'] ?? '?'));
        }
        $request = Request::create($path);
        $request->attributes->add($match);
        $values = iterator_to_array((new RequestAttributeValueResolver())->resolve($request, $metadata[0]), false);
        return $values[0];
    });
}
write($outDir, 't1-content-id.json', 'O19 UrlMatcher + RequestAttributeValueResolver sur AttachmentController::content', $header + ['route' => $contentRoute], $r);

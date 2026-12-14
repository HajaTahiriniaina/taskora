<?php
/*
 * Oracle O20 de T1 : (new JsonResponse(['error' => $s]))->getContent(), par le VRAI code de Symfony présent dans
 * l'image `api`, sur le jeu J de t1-json-cases.json. Lancé par generate-t1.sh, mêmes conditions que t1-oracle.php.
 * Écrit le document (déterministe : ni aléa ni date) sur la sortie standard.
 *
 * Usage : php t1-oracle-json.php <t1-json-cases.json> <id de l'image> <générateur>
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use Symfony\Component\HttpFoundation\JsonResponse;

if ($argc !== 4) {
    fwrite(STDERR, "usage : php t1-oracle-json.php <t1-json-cases.json> <id de l'image> <générateur>\n");
    exit(2);
}
[, $casesPath, $imageId, $generator] = $argv;
$cases = json_decode(file_get_contents($casesPath), true, 512, JSON_THROW_ON_ERROR);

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
$versions = [];
$lock = json_decode(file_get_contents('/app/composer.lock'), true, 512, JSON_THROW_ON_ERROR);
foreach ($lock['packages'] as $p) {
    if ($p['name'] === 'symfony/http-foundation') {
        $versions[$p['name']] = $p['version'];
    }
}

$results = [];
foreach ($cases['J'] as $s) {
    $results[] = ['input' => $s, 'value' => (new JsonResponse(['error' => $s]))->getContent()];
}

echo json_encode([
    'header' => [
        'generator' => $generator,
        'image' => $imageId,
        'php' => PHP_VERSION,
        'packages' => $versions,
        'sources' => $hashes,
        'vendorSources' => [
            'vendor/symfony/http-foundation/JsonResponse.php'
                => hash_file('sha256', '/app/vendor/symfony/http-foundation/JsonResponse.php'),
        ],
        'oracleSha256' => hash_file('sha256', __FILE__),
        'casesSha256' => hash_file('sha256', $casesPath),
        'function' => "O20 (new JsonResponse(['error' => \$s]))->getContent()",
    ],
    'results' => $results,
], JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR) . "\n";

<?php
/*
 * Oracle PHP de la tranche T0 d'attachment-service (attachment-migration.md §12, liste FERMÉE O1 à O14).
 *
 * Exécute le VRAI code de Symfony présent dans l'image `api` (/app/src, /app/vendor) sur les entrées de
 * t0-cases.json et sur un corpus de fichiers synthétiques fabriqué ici (jamais de fichier réel d'utilisateur).
 * Lancé par generate.sh dans un conteneur jetable (`--network none`, `--read-only`, sans variable d'environnement,
 * sans base). Aucune règle n'est recopiée à la main : méthodes publiques appelées directement, méthodes protégées
 * par réflexion, entités créées par ReflectionClass::newInstanceWithoutConstructor et remplies par réflexion ;
 * seules O10 et O11 extraient des instructions du fichier source de l'image par token_get_all (bornes ci-dessous),
 * puis les évaluent avec les variables liées. La garde des sources de generate.sh garantit qu'il s'agit du code de
 * backend/ du dépôt.
 *
 * Usage : php t0-oracle.php <t0-cases.json> <dossier de sortie> <id de l'image> <générateur>
 * Sorties : <sortie>/t0-*.json et <sortie>/corpus/* (déterministes : ni aléa ni date dans les fichiers produits).
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\ApiController;
use App\Controller\AttachmentController;
use App\Controller\UploadController;
use App\Entity\Attachment;
use App\Entity\Comment;
use App\Entity\User;
use App\Service\DocumentPreview;
use App\Service\Presenter;
use App\Service\Uploads;
use App\Storage\FileStorage;
use Doctrine\DBAL\Platforms\MariaDBPlatform;
use Doctrine\DBAL\Types\Type;
use Symfony\Bundle\FrameworkBundle\Routing\AttributeRouteControllerLoader;
use Symfony\Component\HttpFoundation\HeaderUtils;
use Symfony\Component\HttpFoundation\JsonResponse;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpFoundation\Response;
use Symfony\Component\Routing\Matcher\CompiledUrlMatcher;
use Symfony\Component\Routing\Matcher\Dumper\CompiledUrlMatcherDumper;
use Symfony\Component\Routing\RequestContext;
use Symfony\Component\String\Slugger\AsciiSlugger;

if ($argc !== 5) {
    fwrite(STDERR, "usage : php t0-oracle.php <t0-cases.json> <sortie> <id de l'image> <générateur>\n");
    exit(2);
}
[, $casesPath, $outDir, $imageId, $generator] = $argv;
$cases = json_decode(file_get_contents($casesPath), true, 512, JSON_THROW_ON_ERROR);

// ------------------------------------------------------------------ outils

/** Entrée du jeu : chaîne, ou {"b64": …} pour les octets non UTF-8. */
function dec(mixed $v): string
{
    return is_array($v) && isset($v['b64']) ? base64_decode($v['b64'], true) : $v;
}

/** Sortie : chaîne UTF-8 telle quelle, sinon {"b64": …} ; tableaux parcourus. */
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

/** Avertissements PHP relevés pendant un appel (non convertis en exceptions, comme en production). */
$GLOBALS['warnings'] = [];
set_error_handler(function (int $no, string $msg): bool {
    $GLOBALS['warnings'][] = $msg;
    return true;
});

/** Appel protégé : ['value' => …] ou ['exception' => classe, 'message' => …], avertissements joints. */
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

function setProp(object $o, string $class, string $prop, mixed $value): void
{
    (new ReflectionProperty($class, $prop))->setValue($o, $value);
}

function attachment(string $name, string $storageKey): Attachment
{
    $a = (new ReflectionClass(Attachment::class))->newInstanceWithoutConstructor();
    setProp($a, Attachment::class, 'name', $name);
    setProp($a, Attachment::class, 'storageKey', $storageKey);
    setProp($a, Attachment::class, 'thumbKey', null);
    setProp($a, Attachment::class, 'previewKey', null);
    return $a;
}

function chunk(string $type, string $data): string
{
    return pack('N', strlen($data)) . $type . $data . pack('N', crc32($type . $data));
}

// ------------------------------------------------------------------ en-tête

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
$lock = json_decode(file_get_contents('/app/composer.lock'), true, 512, JSON_THROW_ON_ERROR);
$versions = [];
foreach ($lock['packages'] as $p) {
    if (in_array($p['name'], ['symfony/string', 'symfony/http-foundation', 'symfony/routing', 'doctrine/dbal'], true)) {
        $versions[$p['name']] = $p['version'];
    }
}
ob_start();
phpinfo(INFO_MODULES);
$info = ob_get_clean();
$libmagic = preg_match('/^libmagic => (.+)$/m', $info, $m) ? trim($m[1]) : null;

$header = [
    'generator' => $generator,
    'image' => $imageId,
    'php' => PHP_VERSION,
    'fileinfo' => phpversion('fileinfo'),
    'libmagic' => $libmagic,
    'gd' => defined('GD_VERSION') ? GD_VERSION : null,
    'icu' => defined('INTL_ICU_VERSION') ? INTL_ICU_VERSION : null,
    'packages' => $versions,
    'timezone' => date_default_timezone_get(),
    'sources' => $hashes,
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

// ------------------------------------------------------------------ corpus C (synthétique, déterministe)

$corpusDir = $outDir . '/corpus';
@mkdir($corpusDir, 0755, true);
$corpus = [];
$put = function (string $name, string $bytes, string $what) use ($corpusDir, &$corpus): void {
    if (strlen($bytes) >= 65536) {
        throw new LogicException("corpus $name : 64 Kio ou plus");
    }
    file_put_contents($corpusDir . '/' . $name, $bytes);
    $corpus[$name] = $what;
};
$gd = function (callable $writer, int $w, int $h): string {
    $im = imagecreatetruecolor($w, $h);
    for ($x = 0; $x < $w; $x++) {
        for ($y = 0; $y < $h; $y++) {
            imagesetpixel($im, $x, $y, imagecolorallocate($im, ($x * 37) % 256, ($y * 59) % 256, (($x + $y) * 13) % 256));
        }
    }
    ob_start();
    $writer($im);
    return ob_get_clean();
};

$png = $gd(fn ($im) => imagepng($im), 4, 3);
$put('png.png', $png, 'PNG 4 × 3 (GD)');
$sig = "\x89PNG\r\n\x1a\n";
$ihdrGiant = chunk('IHDR', pack('NNCCCCC', 10000, 7000, 8, 2, 0, 0, 0));
$put('png-geant.png', $sig . $ihdrGiant . chunk('IEND', ''), 'PNG 10 000 × 7 000 déclaré dans IHDR, sans IDAT');
$ihdr = chunk('IHDR', pack('NNCCCCC', 33, 17, 8, 6, 0, 0, 0));
$put('png-tronque-apres-ihdr.png', $sig . $ihdr, 'PNG coupé après IHDR (en-tête complet)');
$put('png-tronque-dans-ihdr.png', $sig . substr($ihdr, 0, 10), 'PNG coupé au milieu de IHDR');

$jpeg = $gd(fn ($im) => imagejpeg($im, null, 90), 8, 6);
$put('jpeg-sans-exif.jpg', $jpeg, 'JPEG 8 × 6 (GD), sans Exif');
$tiff = 'II' . pack('v', 42) . pack('V', 8) . pack('v', 1) . pack('vvVvv', 0x0112, 3, 1, 6, 0) . pack('V', 0);
$exif = "Exif\0\0" . $tiff;
$app1 = "\xFF\xE1" . pack('n', strlen($exif) + 2) . $exif;
$xmp = "http://ns.adobe.com/xap/1.0/\0";
$xmp .= str_repeat(' ', 60 * 1024 - strlen($xmp));
$app1Big = "\xFF\xE1" . pack('n', strlen($xmp) + 2) . $xmp;
$put('jpeg-exif.jpg', substr($jpeg, 0, 2) . $app1 . $app1Big . substr($jpeg, 2),
    'JPEG avec APP1 Exif (orientation 6) puis APP1 de 60 Kio avant SOF0');

$gif = fn (string $v, int $w, int $h) => $v . pack('vv', $w, $h) . "\x80\x00\x00" . "\x00\x00\x00\xff\xff\xff"
    . ',' . pack('vvvv', 0, 0, $w, $h) . "\x00" . "\x02\x02\x44\x01\x00" . ';';
$put('gif87a.gif', $gif('GIF87a', 5, 7), 'GIF87a 5 × 7 (octets écrits à la main)');
$put('gif89a.gif', $gif('GIF89a', 9, 3), 'GIF89a 9 × 3 (octets écrits à la main)');

$vp8 = $gd(fn ($im) => imagewebp($im, null, 80), 16, 12);
$put('webp-vp8.webp', $vp8, 'WebP avec perte VP8 16 × 12 (GD)');
$put('webp-vp8l.webp', $gd(fn ($im) => imagewebp($im, null, IMG_WEBP_LOSSLESS), 10, 6), 'WebP sans perte VP8L 10 × 6 (GD)');
$vp8x = 'VP8X' . pack('V', 10) . "\x10\x00\x00\x00" . substr(pack('V', 300 - 1), 0, 3) . substr(pack('V', 200 - 1), 0, 3);
$body = 'WEBP' . $vp8x . substr($vp8, 12);
$put('webp-vp8x.webp', 'RIFF' . pack('V', strlen($body)) . $body, 'WebP étendu VP8X 300 × 200 (octets écrits à la main) + VP8');

$pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
    . "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";
$put('pdf-minimal.pdf', $pdf, 'PDF minimal');
$put('pdf-bom.pdf', "\xEF\xBB\xBF" . $pdf, 'PDF précédé d\'un BOM UTF-8');
$html = "<!DOCTYPE html>\n<html><head><title>t</title></head><body><script>alert(1)</script></body></html>\n";
$put('page.html', $html, 'HTML');
$put('image.svg', "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><script>alert(1)</script></svg>\n", 'SVG avec déclaration XML');
$put('image-sans-decl.svg', "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>\n", 'SVG sans déclaration XML');

$zip = function (string $name, array $files, string $what, ?string $stored = null) use ($corpusDir, &$corpus, $put): void {
    $tmp = $corpusDir . '/.tmp-' . $name;
    @unlink($tmp);
    $z = new ZipArchive();
    if (true !== $z->open($tmp, ZipArchive::CREATE | ZipArchive::OVERWRITE)) {
        throw new LogicException("zip $name");
    }
    foreach ($files as $path => $content) {
        $z->addFromString($path, $content);
        $z->setMtimeName($path, 1796000000);
        if ($path === $stored) {
            $z->setCompressionName($path, ZipArchive::CM_STORE);
        }
    }
    $z->close();
    $bytes = file_get_contents($tmp);
    unlink($tmp);
    $put($name, $bytes, $what);
};
$zip('archive.zip', ['lisezmoi.txt' => "Bonjour\n"], 'ZIP (ZipArchive)');
$zip('document.docx', [
    '[Content_Types].xml' => '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>',
    '_rels/.rels' => '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>',
    'word/document.xml' => '<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Bonjour</w:t></w:r></w:p></w:body></w:document>',
], 'DOCX minimal (ZipArchive)');
$zip('classeur.xlsx', [
    '[Content_Types].xml' => '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/></Types>',
    '_rels/.rels' => '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>',
    'xl/workbook.xml' => '<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets/></workbook>',
], 'XLSX minimal (ZipArchive)');
$zip('texte.odt', [
    'mimetype' => 'application/vnd.oasis.opendocument.text',
    'content.xml' => '<?xml version="1.0" encoding="UTF-8"?><office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" office:version="1.2"><office:body><office:text/></office:body></office:document-content>',
    'META-INF/manifest.xml' => '<?xml version="1.0" encoding="UTF-8"?><manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0"><manifest:file-entry manifest:full-path="/" manifest:media-type="application/vnd.oasis.opendocument.text"/></manifest:manifest>',
], 'ODT minimal (ZipArchive, mimetype non compressé en tête)', 'mimetype');

$put('video.mp4', pack('N', 28) . 'ftyp' . 'isom' . pack('N', 0x200) . 'isomiso2mp41' . pack('N', 8) . 'free'
    . pack('N', 24) . 'mdat' . str_repeat("\0", 16), 'MP4 (boîte ftyp isom)');
$frame = "\xFF\xFB\x90\x64" . str_repeat("\0", 413);
$put('audio.mp3', "ID3\x03\x00\x00\x00\x00\x00\x00" . $frame . $frame . $frame, 'MP3 (ID3v2.3 vide + 3 trames MPEG-1 Layer III)');
$put('texte-utf8.txt', "Bonjour, ceci est un texte UTF-8 : é à ü ß 東京.\nDeuxième ligne.\n", 'texte UTF-8');
$put('donnees.csv', "nom;valeur;date\nAlpha;1;2026-12-08\nBêta;2;2026-12-09\n", 'CSV');
$put('donnees.json', "{\"a\": 1, \"b\": [true, null], \"c\": \"é\"}\n", 'JSON');
$put('message.eml', "From: Alice <alice@exemple.test>\r\nTo: Bruno <bruno@exemple.test>\r\nSubject: Essai\r\n"
    . "Date: Tue, 08 Dec 2026 10:00:00 +0100\r\nMessage-ID: <essai-t0@exemple.test>\r\nMIME-Version: 1.0\r\n"
    . "Content-Type: text/plain; charset=UTF-8\r\n\r\nBonjour.\r\n", 'courriel (EML)');
$put('vide.bin', '', 'fichier vide');
$put('jpeg-renomme.png', $jpeg, 'JPEG renommé .png');
$put('pdf-renomme.jpg', $pdf, 'PDF renommé .jpg');
$put('html-renomme.pdf', $html, 'HTML renommé .pdf');
$put('gif-renomme.webp', $gif('GIF89a', 2, 2), 'GIF renommé .webp');
mt_srand(20261208, MT_RAND_MT19937);
$rnd = '';
for ($i = 0; $i < 4096; $i++) {
    $rnd .= chr(mt_rand(0, 255));
}
$put('aleatoire.bin', $rnd, 'binaire pseudo-aléatoire (graine 20261208)');
ksort($corpus);

// ------------------------------------------------------------------ O1 Uploads::keyFromUrl

$r = [];
foreach ($cases['U'] as $u) {
    $r[] = ['input' => $u] + call(fn () => Uploads::keyFromUrl(dec($u)));
}
write($outDir, 't0-key-from-url.json', 'O1 Uploads::keyFromUrl', $header, $r);

// ------------------------------------------------------------------ O2 routes d'UploadController

$routes = (new AttributeRouteControllerLoader())->load(UploadController::class);
$names = [];
foreach ($routes->all() as $name => $route) {
    $names[$name] = ['path' => $route->getPath(), 'methods' => $route->getMethods(), 'requirements' => $route->getRequirements(),
        'regex' => $route->compile()->getRegex()];
}
$matcher = new CompiledUrlMatcher((new CompiledUrlMatcherDumper($routes))->getCompiledRoutes(), new RequestContext('', 'GET'));
$showName = null;
foreach ($routes->all() as $name => $route) {
    if ('/uploads/{key}' === $route->getPath()) {
        $showName = $name;
    }
}
$r = [];
foreach ($cases['routes'] as $path) {
    $out = call(function () use ($matcher, $path) {
        $p = $matcher->match(dec($path));
        return ['route' => $p['_route'], 'key' => $p['key'] ?? null, 'any' => $p['any'] ?? null];
    });
    $r[] = ['input' => $path, 'show' => isset($out['value']) && $out['value']['route'] === $showName] + $out;
}
write($outDir, 't0-route-match.json', 'O2 CompiledUrlMatcher (routes d\'UploadController, GET)',
    $header + ['routes' => $names, 'showRoute' => $showName], $r);

// ------------------------------------------------------------------ O3 Uploads::storeLocal (stockage bouchon)

$recorder = new class implements FileStorage {
    public array $puts = [];
    public function put(string $key, string $localPath, string $mimeType): void { $this->puts[] = [$key, $mimeType]; }
    public function exists(string $key): bool { throw new LogicException('bouchon'); }
    public function info(string $key): ?array { throw new LogicException('bouchon'); }
    public function delete(string $key): void { throw new LogicException('bouchon'); }
    public function deleteMany(array $keys): void { throw new LogicException('bouchon'); }
    public function download(string $key, string $localPath): void { throw new LogicException('bouchon'); }
    public function readStream(string $key) { throw new LogicException('bouchon'); }
    public function respond(string $key, string $filename, bool $inline, string $contentType): Response { throw new LogicException('bouchon'); }
    public function describe(): string { return 'bouchon'; }
};
$uploads = new Uploads($recorder);
$storeCases = $cases['store'];
foreach (array_keys($corpus) as $file) {
    $storeCases[] = [$file, $file];
}
$r = [];
foreach ($storeCases as [$file, $name]) {
    $recorder->puts = [];
    $month = date('Y/m');
    $out = call(function () use ($uploads, $corpusDir, $file, $name, $recorder, $month) {
        $res = $uploads->storeLocal($corpusDir . '/' . $file, dec($name));
        if (1 !== preg_match('#^(\d{4}/\d{2})/([a-f0-9]{32})/(.+)$#s', $res['key'], $m)) {
            throw new LogicException('clé inattendue : ' . $res['key']);
        }
        if ($m[1] !== $month || 1 !== preg_match('#^' . Uploads::KEY_PATTERN . '$#D', $res['key'])
            || $recorder->puts !== [[$res['key'], $res['mime']]] || $res['url'] !== '/uploads/' . $res['key']) {
            throw new LogicException('contrôle de la clé en échec : ' . $res['key']);
        }
        return ['name' => $res['name'], 'mime' => $res['mime'], 'size' => $res['size'], 'image' => $res['image'],
            'keyTail' => $m[3]];
    });
    if (($out['exception'] ?? null) === LogicException::class) {
        fwrite(STDERR, "O3 $file : " . json_encode($out) . "\n");
        exit(1);
    }
    $r[] = ['file' => $file, 'input' => $name] + $out;
}
write($outDir, 't0-store-local.json', 'O3 Uploads::storeLocal (FileStorage bouchon ; AAAA/MM contrôlé puis retiré, <hex> contrôlé puis retiré)', $header, $r);

// ------------------------------------------------------------------ O4 finfo, getimagesize, mime_content_type

$r = [];
foreach ($corpus as $file => $what) {
    $path = $corpusDir . '/' . $file;
    $GLOBALS['warnings'] = [];
    $size = @getimagesize($path);
    $r[] = [
        'file' => $file,
        'description' => $what,
        'sha256' => hash_file('sha256', $path),
        'bytes' => filesize($path),
        'finfo' => (new finfo(FILEINFO_MIME_TYPE))->file($path),
        'getimagesize' => false === $size ? false : [$size[0], $size[1], $size[2]],
        'mimeContentType' => mime_content_type($path),
    ];
}
write($outDir, 't0-sniff.json', 'O4 finfo(FILEINFO_MIME_TYPE)->file, @getimagesize, mime_content_type', $header, $r);

// ------------------------------------------------------------------ O5 Uploads::delivery

$r = [];
foreach ($cases['K'] as $key) {
    $r[] = ['input' => $key] + call(fn () => Uploads::delivery(dec($key)));
}
write($outDir, 't0-delivery.json', 'O5 Uploads::delivery', $header, $r);

// ------------------------------------------------------------------ O6 Uploads::asciiFallback, O7 HeaderUtils::makeDisposition

$r6 = [];
$r7 = [];
foreach ($cases['N'] as $name) {
    $fallback = call(fn () => Uploads::asciiFallback(dec($name)));
    $r6[] = ['input' => $name] + $fallback;
    foreach (['inline', 'attachment'] as $d) {
        $r7[] = ['input' => $name, 'disposition' => $d]
            + call(fn () => HeaderUtils::makeDisposition($d, dec($name), Uploads::asciiFallback(dec($name))));
    }
}
write($outDir, 't0-ascii-fallback.json', 'O6 Uploads::asciiFallback', $header, $r6);
write($outDir, 't0-disposition.json', 'O7 HeaderUtils::makeDisposition($d, $name, Uploads::asciiFallback($name))', $header, $r7);

// ------------------------------------------------------------------ O8 / O9 Attachment::getExtension, isImage, DocumentPreview::supports

$r = [];
foreach (array_merge($cases['couples'], $cases['officeCouples']) as [$name, $key]) {
    $a = attachment(dec($name), dec($key));
    $r[] = ['name' => $name, 'storageKey' => $key,
        'extension' => call(fn () => $a->getExtension()),
        'isImage' => call(fn () => $a->isImage()),
        'supports' => call(fn () => DocumentPreview::supports($a))];
}
write($outDir, 't0-attachment-naming.json', 'O8 Attachment::getExtension, Attachment::isImage ; O9 DocumentPreview::supports', $header, $r);

// ------------------------------------------------------------------ O10 renommage (extraction O-ext)

/**
 * Instructions d'AttachmentController::rename extraites du source de l'image par token_get_all :
 * de l'instruction « $ext = pathinfo( » à « $attachment->setName($name); » incluse.
 */
function extractRename(): string
{
    $tokens = token_get_all(file_get_contents('/app/src/Controller/AttachmentController.php'));
    $text = fn ($t) => is_array($t) ? $t[1] : $t;
    $inRename = false;
    $start = null;
    $n = count($tokens);
    for ($i = 0; $i < $n; $i++) {
        $t = $tokens[$i];
        if (is_array($t) && T_FUNCTION === $t[0]) {
            $j = $i + 1;
            while (is_array($tokens[$j]) && T_WHITESPACE === $tokens[$j][0]) {
                $j++;
            }
            $inRename = is_array($tokens[$j]) && 'rename' === $tokens[$j][1];
        }
        if (!$inRename) {
            continue;
        }
        if (null === $start && is_array($t) && T_VARIABLE === $t[0] && '$ext' === $t[1]) {
            $rest = '';
            for ($j = $i; $j < $i + 6 && $j < $n; $j++) {
                $rest .= $text($tokens[$j]);
            }
            if (str_starts_with(preg_replace('/\s+/', '', $rest), '$ext=pathinfo(')) {
                $start = $i;
            }
        }
        if (null !== $start && is_array($t) && T_VARIABLE === $t[0] && '$attachment' === $t[1]) {
            $rest = '';
            for ($j = $i; $j < $i + 7 && $j < $n; $j++) {
                $rest .= $text($tokens[$j]);
            }
            if ('$attachment->setName($name);' === $rest) {
                $code = '';
                for ($j = $start; $j < $i + 7; $j++) {
                    $code .= $text($tokens[$j]);
                }
                return $code;
            }
        }
    }
    throw new LogicException('extraction O10 impossible : bornes introuvables dans AttachmentController::rename');
}

$renameCode = extractRename();
$controller = (new ReflectionClass(AttachmentController::class))->newInstanceWithoutConstructor();
$body = new ReflectionMethod(ApiController::class, 'body');
$requireString = new ReflectionMethod(ApiController::class, 'requireString');
$r = [];
foreach ($cases['R'] as [$old, $raw]) {
    $out = call(function () use ($old, $raw, $controller, $body, $requireString, $renameCode) {
        $request = Request::create('/api/attachments/1', 'PATCH', [], [], [], [], $raw);
        $name = $requireString->invoke($controller, $body->invoke($controller, $request), 'name');
        $attachment = attachment(dec($old), '2026/11/' . str_repeat('a', 32) . '/x.bin');
        eval($renameCode);
        return $attachment->getName();
    });
    $r[] = ['oldName' => $old, 'body' => $raw] + $out;
}
write($outDir, 't0-rename.json', 'O10 ApiController::body, ApiController::requireString, AttachmentController::rename (extrait), Attachment::setName',
    $header + ['extracted' => $renameCode], $r);

// ------------------------------------------------------------------ O11 AttachmentRepository::downloadName (extraction O-ext)

/** Expression « match ($key) { … } » de AttachmentRepository::downloadName, extraite par token_get_all. */
function extractDownloadName(): string
{
    $tokens = token_get_all(file_get_contents('/app/src/Repository/AttachmentRepository.php'));
    $text = fn ($t) => is_array($t) ? $t[1] : $t;
    $inFunction = false;
    $n = count($tokens);
    for ($i = 0; $i < $n; $i++) {
        $t = $tokens[$i];
        if (is_array($t) && T_FUNCTION === $t[0]) {
            $j = $i + 1;
            while (is_array($tokens[$j]) && T_WHITESPACE === $tokens[$j][0]) {
                $j++;
            }
            $inFunction = is_array($tokens[$j]) && 'downloadName' === $tokens[$j][1];
        }
        if ($inFunction && is_array($t) && T_MATCH === $t[0]) {
            $code = '';
            $depth = 0;
            for ($j = $i; $j < $n; $j++) {
                $s = $text($tokens[$j]);
                $code .= $s;
                if ('{' === $s) {
                    $depth++;
                } elseif ('}' === $s) {
                    $depth--;
                    if (0 === $depth) {
                        return $code;
                    }
                }
            }
        }
    }
    throw new LogicException('extraction O11 impossible : match introuvable dans AttachmentRepository::downloadName');
}

$matchCode = extractDownloadName();
$r = [];
foreach ($cases['D'] as $row) {
    $a = attachment(dec($row['name']), $row['storageKey']);
    setProp($a, Attachment::class, 'thumbKey', $row['thumbKey']);
    setProp($a, Attachment::class, 'previewKey', $row['previewKey']);
    $keys = ['original' => $row['storageKey'], 'casse' => strtoupper($row['storageKey'])];
    if (null !== $row['thumbKey']) {
        $keys['miniature'] = $row['thumbKey'];
    }
    if (null !== $row['previewKey']) {
        $keys['apercu'] = $row['previewKey'];
    }
    foreach ($keys as $kind => $key) {
        $r[] = ['row' => $row, 'kind' => $kind, 'key' => $key]
            + call(function () use ($a, $key, $matchCode) {
                return eval('return ' . $matchCode . ';');
            });
    }
}
foreach ($cases['unknownKeys'] as $key) {
    $r[] = ['row' => null, 'kind' => 'aucune-ligne', 'key' => $key] + call(fn () => basename($key));
}
write($outDir, 't0-download-name.json', 'O11 AttachmentRepository::downloadName (match extrait), basename($key) sans ligne (UploadController::show)',
    $header + ['extracted' => $matchCode], $r);

// ------------------------------------------------------------------ O12 Presenter::attachment

$presenter = new Presenter();
$platform = new MariaDBPlatform();
$datetime = Type::getType('datetime_immutable');
$r = [];
foreach ($cases['P'] as $row) {
    $out = call(function () use ($row, $presenter, $platform, $datetime) {
        $a = attachment($row['name'], $row['storageKey']);
        setProp($a, Attachment::class, 'id', $row['id']);
        setProp($a, Attachment::class, 'mimeType', $row['mimeType']);
        setProp($a, Attachment::class, 'size', $row['size']);
        setProp($a, Attachment::class, 'thumbKey', $row['thumbKey']);
        setProp($a, Attachment::class, 'previewKey', $row['previewKey']);
        setProp($a, Attachment::class, 'createdAt', $datetime->convertToPHPValue($row['createdAt'], $platform));
        $comment = null;
        if (null !== $row['commentId']) {
            $comment = (new ReflectionClass(Comment::class))->newInstanceWithoutConstructor();
            setProp($comment, Comment::class, 'id', $row['commentId']);
        }
        setProp($a, Attachment::class, 'comment', $comment);
        $user = null;
        if (null !== $row['uploader']) {
            $user = (new ReflectionClass(User::class))->newInstanceWithoutConstructor();
            foreach (['id', 'name', 'email', 'avatarColor'] as $p) {
                setProp($user, User::class, $p, $row['uploader'][$p]);
            }
        }
        setProp($a, Attachment::class, 'uploader', $user);
        return (new JsonResponse($presenter->attachment($a)))->getContent();
    });
    $r[] = ['row' => $row] + $out;
}
write($outDir, 't0-presenter.json', 'O12 new JsonResponse(Presenter::attachment($a))->getContent() (created_at hydraté par le type datetime_immutable de Doctrine)', $header, $r);

// ------------------------------------------------------------------ O13 primitives

$r = [];
foreach (array_merge($cases['N'], $cases['K']) as $s) {
    $v = dec($s);
    $r[] = ['input' => $s,
        'extension' => call(fn () => pathinfo($v, PATHINFO_EXTENSION)),
        'filename' => call(fn () => pathinfo($v, PATHINFO_FILENAME)),
        'basename' => call(fn () => basename($v)),
        'trim' => call(fn () => trim($v)),
        'mbSubstr255' => call(fn () => mb_substr($v, 0, 255))];
}
write($outDir, 't0-primitives.json', 'O13 pathinfo(EXTENSION), pathinfo(FILENAME), basename, trim, mb_substr($s, 0, 255)', $header, $r);

// ------------------------------------------------------------------ O14 AsciiSlugger::slug

$slugger = new AsciiSlugger();
$inputs = [];
foreach ($cases['N'] as $name) {
    $inputs[] = is_array($name) ? ['b64' => base64_encode(pathinfo(dec($name), PATHINFO_FILENAME))] : pathinfo($name, PATHINFO_FILENAME);
}
$inputs = array_merge($inputs, $cases['slugExtra']);
$seen = [];
$r = [];
foreach ($inputs as $s) {
    $id = json_encode($s);
    if (isset($seen[$id])) {
        continue;
    }
    $seen[$id] = true;
    $r[] = ['input' => $s] + call(fn () => (string) $slugger->slug(dec($s)));
}
write($outDir, 't0-slug.json', 'O14 (string) (new AsciiSlugger())->slug($s)', $header, $r);

file_put_contents($outDir . '/t0-corpus.json', json_encode(['header' => $header, 'files' => $corpus],
    JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR) . "\n");
fwrite(STDOUT, "oracle T0 : " . count($corpus) . " fichiers de corpus\n");

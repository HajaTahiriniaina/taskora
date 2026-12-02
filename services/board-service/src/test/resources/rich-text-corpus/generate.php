<?php
/**
 * Generateur des sorties attendues du corpus de nettoyage HTML (SC-CARD-041, B-ADR-7 §5).
 *
 * Rejoue `RichText::clean` du backend Symfony (code copie ci-dessous, sans l'injection de dependance) avec le VRAI
 * `symfony/html-sanitizer` configure comme `app.rich_text` (html_sanitizer.yaml, copie de
 * backend/config/packages/html_sanitizer.yaml). Aucune base, aucun secret, aucun reseau.
 *
 * Usage : voir generate.sh. Variables d'environnement lues : CORPUS_DIR (defaut : repertoire du script), VENDOR_DIR (composer),
 * RICHTEXT_SHA256 (empreinte de backend/src/Service/RichText.php au moment de la copie, informatif).
 *
 * Entree  : inputs.json  { cases: [{id, group, scenarios, comment, input | inputRepeat{prefix,unit,count,suffix}}] }
 * Sortie  : corpus.json  { meta, cases: [{..., html, input|inputRepeat, expected | expectedGzipBase64, expectedBytes}] }
 *   - expected = valeur retournee par RichText::clean (chaine, ou null) ;
 *   - au-dela de 4096 octets, l'entree est decrite par inputRepeat et la sortie par expectedGzipBase64 (gzip + base64) ;
 *   - html = RichText::isHtml(trim(input)) : faux = texte ou Markdown herite, stocke tel quel.
 */

use Symfony\Component\HtmlSanitizer\HtmlSanitizer;
use Symfony\Component\HtmlSanitizer\HtmlSanitizerConfig;
use Symfony\Component\Yaml\Yaml;

$vendor = getenv('VENDOR_DIR') ?: __DIR__.'/vendor';
require $vendor.'/autoload.php';

$dir = getenv('CORPUS_DIR') ?: __DIR__;

// ---- Configuration app.rich_text, lue dans la copie du YAML (memes cles que le FrameworkBundle)
$yaml = Yaml::parseFile($dir.'/html_sanitizer.yaml');
$c = $yaml['framework']['html_sanitizer']['sanitizers']['app.rich_text'];
$config = new HtmlSanitizerConfig();
foreach ($c['allow_elements'] as $element => $attributes) {
    $config = $config->allowElement($element, $attributes);
}
$config = $config
    ->allowLinkSchemes($c['allowed_link_schemes'])
    ->allowMediaSchemes($c['allowed_media_schemes'])
    ->allowRelativeLinks($c['allow_relative_links'])
    ->allowRelativeMedias($c['allow_relative_medias'])
    ->withMaxInputLength($c['max_input_length']);
foreach ($c['force_attributes'] as $element => $attributes) {
    foreach ($attributes as $name => $value) {
        $config = $config->forceAttribute($element, $name, $value);
    }
}
$sanitizer = new HtmlSanitizer($config);

// ---- Copie de backend/src/Service/RichText.php (corps de clean, isHtml, sanitizeStyles)
final class RichTextCopy
{
    public function __construct(private HtmlSanitizer $sanitizer) {}

    public function clean(?string $value): ?string
    {
        $value = trim((string) $value);
        if ('' === $value) {
            return null;
        }
        if (!self::isHtml($value)) {
            return $value;
        }
        $html = $this->sanitizeStyles($this->sanitizer->sanitize($value));
        // An editor left empty produces "<p></p>"
        return '' === trim(strip_tags($html, '<img><hr><input>')) ? null : $html;
    }

    public static function isHtml(string $value): bool
    {
        return (bool) preg_match('/^\s*<(p|h[1-6]|ul|ol|blockquote|pre|div|hr|img|span|strong|em|a|br)[\s>\/]/i', $value);
    }

    private function sanitizeStyles(string $html): string
    {
        return (string) preg_replace_callback('/\sstyle="([^"]*)"/i', function ($m) {
            $kept = [];
            foreach (explode(';', html_entity_decode($m[1])) as $decl) {
                if (preg_match('/^\s*(color|background-color)\s*:\s*(#[0-9a-f]{3,8}|rgba?\([\d\s,.%]+\)|var\(--[a-z0-9-]+\)|[a-z]+)\s*$/i', $decl, $d)
                    || preg_match('/^\s*(text-align)\s*:\s*(left|right|center|justify)\s*$/i', $decl, $d)) {
                    $kept[] = strtolower($d[1]).': '.$d[2];
                }
            }
            return $kept ? ' style="'.htmlspecialchars(implode('; ', $kept)).'"' : '';
        }, $html);
    }
}

$richText = new RichTextCopy($sanitizer);

function installed(string $package): ?string
{
    $json = json_decode(file_get_contents($GLOBALS['vendor'].'/composer/installed.json'), true);
    foreach ($json['packages'] as $p) {
        if ($p['name'] === $package) {
            return $p['version'];
        }
    }
    return null;
}

$in = json_decode(file_get_contents($dir.'/inputs.json'), true, 512, JSON_THROW_ON_ERROR);
$out = [];
foreach ($in['cases'] as $case) {
    if (isset($case['inputRepeat'])) {
        $r = $case['inputRepeat'];
        $input = $r['prefix'].str_repeat($r['unit'], $r['count']).$r['suffix'];
    } else {
        $input = $case['input'];
    }
    $expected = $richText->clean($input);
    $entry = $case;
    $entry['html'] = null !== $input && RichTextCopy::isHtml(trim($input));
    $entry['inputBytes'] = null === $input ? null : strlen($input);
    if (null === $expected || strlen($expected) <= 4096) {
        $entry['expected'] = $expected;
    } else {
        $entry['expectedBytes'] = strlen($expected);
        $entry['expectedGzipBase64'] = base64_encode(gzencode($expected, 9, FORCE_GZIP));
    }
    $out[] = $entry;
}

$meta = [
    'generator' => 'generate.php (rejoue RichText::clean avec symfony/html-sanitizer)',
    'php' => PHP_VERSION,
    'symfony/html-sanitizer' => installed('symfony/html-sanitizer'),
    'league/uri' => installed('league/uri'),
    'symfony/yaml' => installed('symfony/yaml'),
    'richTextPhpSha256' => getenv('RICHTEXT_SHA256') ?: null,
    'config' => 'html_sanitizer.yaml (app.rich_text)',
    'maxInputLengthBytes' => $c['max_input_length'],
    'note' => 'Les sorties sont comparees par ARBRE (jsoup), pas par octets (B-ADR-7 §4).',
    'caseCount' => count($out),
];

file_put_contents(
    $dir.'/corpus.json',
    json_encode(['meta' => $meta, 'cases' => $out], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR)."\n"
);
echo count($out)." cas ecrits dans corpus.json (html-sanitizer ".$meta['symfony/html-sanitizer'].", PHP ".PHP_VERSION.")\n";

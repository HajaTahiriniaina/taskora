<?php
/*
 * Oracle PHP de la tranche T3 (ordre de travail T3 §2 point 3, B-ADR-15) : exécute le VRAI code de Symfony
 * (CardController::normalizeValue et ::displayValue, CustomFieldController::cleanOptions, appelés par réflexion)
 * et le VRAI type `json` de Doctrine DBAL (Type::getType('json')->convertToDatabaseValue(…, new MariaDBPlatform()))
 * sur chaque entrée de t3-corpus.json. Lancé par generate.sh dans un conteneur jetable de l'image `api`
 * (`--network none`, sans variable d'environnement, sans base). Écrit le JSON sur la sortie standard.
 *
 * Usage : php t3-oracle.php <corpus.json> <values|options> <id de l'image>
 *
 * Statuts : `set` (valeur écrite), `clear` (valeur effacée), `400:<message>` (BadRequestHttpException de Symfony),
 * `500:<classe>` (toute autre exception : Symfony répond 500). Entrées « volatile » (dates relatives) : statut seul.
 * Identifiants d'options générés (random_bytes) : contrôlés par ^[0-9a-f]{8}$ puis remplacés par "<generated>".
 * Sortie déterministe : aucune date courante, aucun aléa.
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\CardController;
use App\Controller\CustomFieldController;
use App\Entity\CustomField;
use Doctrine\DBAL\Platforms\MariaDBPlatform;
use Doctrine\DBAL\Types\Type;
use Symfony\Component\HttpKernel\Exception\BadRequestHttpException;

if ($argc !== 4 || !in_array($argv[2], ['values', 'options'], true)) {
    fwrite(STDERR, "usage : php t3-oracle.php <corpus.json> <values|options> <id de l'image>\n");
    exit(2);
}
$corpusPath = $argv[1];
$mode = $argv[2];
$imageId = $argv[3];
$corpus = json_decode(file_get_contents($corpusPath), true, 512, JSON_THROW_ON_ERROR);

$sources = [
    'Controller/CardController.php',
    'Controller/CustomFieldController.php',
    'Controller/ApiController.php',
    'Entity/CustomField.php',
    'Entity/Board.php',
];
$hashes = [];
foreach ($sources as $s) {
    $hashes['src/' . $s] = hash_file('sha256', '/app/src/' . $s);
}

$platform = new MariaDBPlatform();
$jsonType = Type::getType('json');
$card = (new ReflectionClass(CardController::class))->newInstanceWithoutConstructor();
$fieldController = (new ReflectionClass(CustomFieldController::class))->newInstanceWithoutConstructor();
$normalize = new ReflectionMethod(CardController::class, 'normalizeValue');
$display = new ReflectionMethod(CardController::class, 'displayValue');
$clean = new ReflectionMethod(CustomFieldController::class, 'cleanOptions');

/** Avertissements PHP relevés (non levés : php_errors.throw = kernel.debug = false en production). */
$warnings = [];
set_error_handler(function (int $no, string $msg) use (&$warnings): bool {
    $warnings[] = $msg;
    return true;
});

/** Corps tel que le lit ApiController::body. */
function body(string $raw): array
{
    if ('' === $raw) {
        return [];
    }
    $data = json_decode($raw, true);
    if (!is_array($data)) {
        throw new BadRequestHttpException('JSON invalide.');
    }
    return $data;
}

function status(Throwable $e): string
{
    return $e instanceof BadRequestHttpException ? '400:' . $e->getMessage() : '500:' . get_class($e);
}

function field(string $type, string $name, array $options): CustomField
{
    $f = (new ReflectionClass(CustomField::class))->newInstanceWithoutConstructor();
    (new ReflectionProperty(CustomField::class, 'type'))->setValue($f, $type);
    (new ReflectionProperty(CustomField::class, 'name'))->setValue($f, $name);
    (new ReflectionProperty(CustomField::class, 'options'))->setValue($f, $options);
    return $f;
}

$results = [];
if ('values' === $mode) {
    foreach ($corpus['values'] as $entry) {
        $warnings = [];
        $field = field($entry['type'], $corpus['fieldName'], $corpus['selectOptions']);
        $volatile = (bool) ($entry['volatile'] ?? false);
        $out = ['id' => $entry['id'], 'type' => $entry['type'], 'body' => $entry['body']];
        if ($volatile) {
            $out['volatile'] = true;
        }
        try {
            // Ordre de CardController::setCustomValue : normalisation, historique (valeur affichée), flush.
            $value = $normalize->invoke($card, $field, body($entry['body'])['value'] ?? null);
            $data = ['field' => $field->getName(), 'value' => null === $value ? null : $display->invoke($card, $field, $value)];
            $activity = $jsonType->convertToDatabaseValue($data, $platform);
            $stored = null === $value ? null : $jsonType->convertToDatabaseValue($value, $platform);
            $out['status'] = null === $value ? 'clear' : 'set';
            if (!$volatile) {
                $out['stored'] = $stored;
                $out['display'] = $data['value'];
                $out['activityData'] = $activity;
            }
        } catch (Throwable $e) {
            $out['status'] = status($e);
        }
        if ($warnings && !$volatile) {
            $out['warnings'] = $warnings;
        }
        $results[] = $out;
    }
} else {
    foreach ($corpus['options'] as $entry) {
        $warnings = [];
        $out = ['id' => $entry['id'], 'body' => $entry['body']];
        try {
            $data = body($entry['body']);
            $raw = $data['options'] ?? [];
            $cleaned = $clean->invoke($fieldController, $raw);
            // Identifiants générés : position des entrées retenues dont l'id était absent ou null.
            $kept = [];
            foreach ((array) $raw as $o) {
                if ('' === trim((string) ($o['label'] ?? ''))) {
                    continue;
                }
                $kept[] = null === ($o['id'] ?? null);
            }
            foreach ($cleaned as $i => $option) {
                if ($kept[$i]) {
                    if (1 !== preg_match('/^[0-9a-f]{8}$/', $option['id'])) {
                        throw new LogicException('identifiant généré inattendu : ' . $option['id']);
                    }
                    $cleaned[$i]['id'] = '<generated>';
                }
            }
            $out['status'] = 'set';
            $out['stored'] = $jsonType->convertToDatabaseValue($cleaned, $platform);
        } catch (LogicException $e) {
            fwrite(STDERR, $e->getMessage() . "\n");
            exit(1);
        } catch (Throwable $e) {
            $out['status'] = status($e);
        }
        if ($warnings) {
            $out['warnings'] = $warnings;
        }
        $results[] = $out;
    }
}
restore_error_handler();

$header = [
    'generator' => 'services/board-service/src/test/resources/php-oracle/generate.sh',
    'mode' => $mode,
    'image' => $imageId,
    'php' => PHP_VERSION,
    'doctrineDbal' => Composer\InstalledVersions::getPrettyVersion('doctrine/dbal'),
    'serializePrecision' => ini_get('serialize_precision'),
    'precision' => ini_get('precision'),
    'timezone' => date_default_timezone_get(),
    'mbstring' => phpversion('mbstring'),
    'sources' => $hashes,
    'oracleSha256' => hash_file('sha256', __FILE__),
    'corpusSha256' => hash_file('sha256', $corpusPath),
];
$document = ['header' => $header];
if ('values' === $mode) {
    $document['fieldName'] = $corpus['fieldName'];
    $document['selectOptions'] = $corpus['selectOptions'];
}
$document['results'] = $results;
echo json_encode($document, JSON_THROW_ON_ERROR | JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRESERVE_ZERO_FRACTION), "\n";

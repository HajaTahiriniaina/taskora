<?php
/*
 * Oracle PHP de la tranche T5 (ordre de travail T5 §2 point 4, B-ADR-17 point 9) : exécute le VRAI code de Symfony
 * présent dans l'image `api` pour :
 *   1. le seuil de Trash::purgeExpired : `new \DateTimeImmutable("-$days days")` (date.timezone = Europe/Paris de
 *      l'image), lié à la requête DQL `deletedAt < :d` par le vrai ParameterTypeInferer de Doctrine ORM puis converti
 *      par le vrai type DBAL inféré (MariaDBPlatform) : c'est cette chaîne « Y-m-d H:i:s » que MariaDB compare à
 *      deleted_at (DATETIME, heure murale) ; un élément est purgé si et seulement si deleted_at < cette chaîne ;
 *   2. la représentation d'un élément de la corbeille : `deletedAt` et `purgeAt` de TrashController::deletion (méthode
 *      privée appelée par réflexion sur une entité Board réelle), deleted_at hydraté par le vrai type
 *      `datetime_immutable` de Doctrine (même oracle que SC-ATTACH-029, question Q-T0-2).
 *
 * Horloge fixée : PHP ne permet pas de fixer l'heure du constructeur. Pour chaque instant `now` du corpus, le seuil est
 * calculé par `(new DateTimeImmutable('@'.ts))->setTimezone(fuseau par défaut)->modify("-$days days")`, ce qui est la
 * même opération de timelib que `new DateTimeImmutable("-$days days")` (date relative appliquée à « maintenant » dans
 * le fuseau par défaut). L'oracle le vérifie à l'heure réelle (en-tête `constructorEquivalence`), et vérifie que la
 * ligne `$before = new \DateTimeImmutable("-$days days");` est présente à l'identique dans /app/src/Service/Trash.php.
 *
 * Lancé par t5-generate.sh dans un conteneur jetable de l'image `api` (`--network none`, sans variable
 * d'environnement, sans base). Écrit le JSON sur la sortie standard. Sortie déterministe (hors en-tête
 * `constructorEquivalence.checkedAt`, absent volontairement : seule la conclusion booléenne est écrite).
 *
 * Usage : php t5-oracle.php <t5-cases.json> <id de l'image>
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\TrashController;
use App\Entity\Board;
use App\Service\Trash;
use Doctrine\DBAL\Platforms\MariaDBPlatform;
use Doctrine\DBAL\Types\Type;
use Doctrine\ORM\Query\ParameterTypeInferer;

if ($argc !== 3) {
    fwrite(STDERR, "usage : php t5-oracle.php <t5-cases.json> <id de l'image>\n");
    exit(2);
}
$casesPath = $argv[1];
$imageId = $argv[2];
$cases = json_decode(file_get_contents($casesPath), true, 512, JSON_THROW_ON_ERROR);

// ------------------------------------------------------------------ lignes vérifiées dans /app/src
function requireLines(string $file, array $lines): void
{
    $trimmed = array_map('trim', explode("\n", file_get_contents($file)));
    foreach ($lines as $line) {
        if (!in_array($line, $trimmed, true)) {
            fwrite(STDERR, "ligne absente de $file : $line\n");
            exit(1);
        }
    }
}
requireLines('/app/src/Service/Trash.php', [
    '$before = new \DateTimeImmutable("-$days days");',
    "foreach (\$this->em->createQuery('SELECT b FROM App\\Entity\\Board b WHERE b.deletedAt < :d')->setParameter('d', \$before)->toIterable() as \$b) {",
    "foreach (\$this->em->createQuery('SELECT l FROM App\\Entity\\BoardList l WHERE l.deletedAt < :d')->setParameter('d', \$before)->getResult() as \$l) {",
    "foreach (\$this->em->createQuery('SELECT c FROM App\\Entity\\Card c WHERE c.deletedAt < :d')->setParameter('d', \$before)->getResult() as \$c) {",
    "return \$deletedAt?->modify('+'.self::RETENTION_DAYS.' days');",
    'public const RETENTION_DAYS = 30;',
]);
requireLines('/app/src/Controller/TrashController.php', [
    "'deletedAt' => \$o->getDeletedAt()?->format(\\DateTimeInterface::ATOM),",
    "'purgeAt' => Trash::expiresAt(\$o->getDeletedAt())?->format(\\DateTimeInterface::ATOM),",
]);

$sources = [
    'src/Service/Trash.php', 'src/Command/TrashPurgeCommand.php', 'src/Controller/TrashController.php',
    'src/Entity/Board.php', 'src/Entity/BoardList.php', 'src/Entity/Card.php', 'composer.lock',
];
$hashes = [];
foreach ($sources as $s) {
    $hashes[$s] = hash_file('sha256', '/app/' . $s);
}

$zone = new DateTimeZone(date_default_timezone_get());
$platform = new MariaDBPlatform();
$days = (int) $cases['days'];

// ------------------------------------------------------------------ équivalence constructeur / modify (heure réelle)
$equivalent = false;
for ($try = 0; $try < 3 && !$equivalent; ++$try) {
    $a = new DateTimeImmutable("-$days days");
    $b = (new DateTimeImmutable())->modify("-$days days");
    $equivalent = $a->format('Y-m-d H:i:s P e') === $b->format('Y-m-d H:i:s P e');
}
if (!$equivalent) {
    fwrite(STDERR, "new DateTimeImmutable(\"-$days days\") et modify(\"-$days days\") divergent à l'heure réelle\n");
    exit(1);
}

/** Valeur liée par Doctrine à `:d` (vrai inféreur de type de l'ORM, vrai type DBAL). */
function bound(DateTimeImmutable $before, MariaDBPlatform $platform): array
{
    $type = ParameterTypeInferer::inferType($before);
    $typeName = is_string($type) ? $type : (is_object($type) ? $type::class . '::' . $type->name : (string) $type);
    if (!is_string($type)) {
        fwrite(STDERR, "type inféré inattendu : $typeName\n");
        exit(1);
    }
    return [$typeName, Type::getType($type)->convertToDatabaseValue($before, $platform)];
}

function wallAt(DateTimeImmutable $nowParis, string $modifier): string
{
    return $nowParis->modify($modifier)->format('Y-m-d H:i:s');
}

function shiftWall(string $wall, int $seconds, DateTimeZone $utc): string
{
    // Arithmétique sur l'heure murale (chaîne DATETIME), indépendante du fuseau : UTC sans changement d'heure.
    return (new DateTimeImmutable($wall, $utc))->modify(sprintf('%+d seconds', $seconds))->format('Y-m-d H:i:s');
}

$utc = new DateTimeZone('UTC');
$thresholds = [];
foreach ($cases['nows'] as $c) {
    $now = new DateTimeImmutable($c['now']); // instant exact (décalage explicite dans le corpus)
    $nowParis = (new DateTimeImmutable('@' . $now->getTimestamp()))->setTimezone($zone);
    $before = $nowParis->modify("-$days days");
    [$typeName, $boundValue] = bound($before, $platform);

    $candidates = [];
    $add = function (string $label, string $wall) use (&$candidates, $boundValue): void {
        foreach ($candidates as $existing) {
            if ($existing['deletedAt'] === $wall) {
                return;
            }
        }
        // MariaDB compare deux DATETIME ; « Y-m-d H:i:s » de largeur fixe : ordre des chaînes = ordre des dates.
        $candidates[] = ['label' => $label, 'deletedAt' => $wall, 'purged' => strcmp($wall, $boundValue) < 0];
    };
    $add('seuil - 1 s', shiftWall($boundValue, -1, $utc));
    $add('seuil', $boundValue);
    $add('seuil + 1 s', shiftWall($boundValue, 1, $utc));
    $add('seuil - 1 h (heure murale)', shiftWall($boundValue, -3600, $utc));
    $add('seuil + 1 h (heure murale)', shiftWall($boundValue, 3600, $utc));
    $add('now - 31 days', wallAt($nowParis, '-31 days'));
    $add('now - 30 days - 1 minute', wallAt($nowParis, '-30 days -1 minute'));
    $add('now - 29 days', wallAt($nowParis, '-29 days'));
    foreach ($c['deletedAt'] ?? [] as $wall) {
        $add('corpus', $wall);
    }

    $thresholds[] = [
        'id' => $c['id'],
        'comment' => $c['comment'] ?? null,
        'now' => $c['now'],
        'nowParis' => $nowParis->format(DateTimeInterface::ATOM),
        'threshold' => $before->format(DateTimeInterface::ATOM),
        'boundType' => $typeName,
        'bound' => $boundValue,
        'candidates' => $candidates,
    ];
}

// ------------------------------------------------------------------ représentation (deletedAt, purgeAt)
$datetime = Type::getType('datetime_immutable');
$controller = (new ReflectionClass(TrashController::class))->newInstanceWithoutConstructor();
$deletion = new ReflectionMethod(TrashController::class, 'deletion');
$board = (new ReflectionClass(Board::class))->newInstanceWithoutConstructor();
$deletedAtProp = new ReflectionProperty(Board::class, 'deletedAt');
$deletedByProp = new ReflectionProperty(Board::class, 'deletedBy');
$deletedByProp->setValue($board, null);

$display = [];
foreach ($cases['display'] as $d) {
    $hydrated = $datetime->convertToPHPValue($d['deletedAt'], $platform);
    $deletedAtProp->setValue($board, $hydrated);
    $out = $deletion->invoke($controller, $board);
    $display[] = [
        'id' => $d['id'],
        'comment' => $d['comment'] ?? null,
        'deletedAtDb' => $d['deletedAt'],
        'deletedAt' => $out['deletedAt'],
        'purgeAt' => $out['purgeAt'],
        // Pour information : constructeur sur la même chaîne (sans Doctrine).
        'constructor' => (new DateTimeImmutable($d['deletedAt']))->format(DateTimeInterface::ATOM),
    ];
}

$result = [
    'header' => [
        'generator' => 'services/board-service/src/test/resources/php-oracle/t5-oracle.php',
        'image' => $imageId,
        'php' => PHP_VERSION,
        'timezone' => date_default_timezone_get(),
        'tzdata' => timezone_version_get(),
        'doctrineOrm' => \Composer\InstalledVersions::getPrettyVersion('doctrine/orm'),
        'doctrineDbal' => \Composer\InstalledVersions::getPrettyVersion('doctrine/dbal'),
        'days' => $days,
        'constructorEquivalence' => $equivalent,
        'sources' => $hashes,
        'script' => hash_file('sha256', __FILE__),
        'cases' => hash_file('sha256', $casesPath),
        'rule' => 'purgé si et seulement si deleted_at (heure murale) < bound ; bound = format Y-m-d H:i:s du seuil (microsecondes tronquées)',
    ],
    'thresholds' => $thresholds,
    'display' => $display,
];
echo json_encode($result, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR), "\n";

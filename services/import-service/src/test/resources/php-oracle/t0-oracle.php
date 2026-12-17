<?php
/*
 * Oracle PHP de la tranche T0 d'import-service (backend-hexagonal.md I-ADR-8, liste FERMÉE) :
 *   t0-norm.json, t0-colors.json, t0-date-from-id.json, t0-history.json, t0-links.json, t0-file-url.json,
 *   t0-credentials.json, t0-import.json (projection de l'import complet), à partir de t0-cases.json et exports/*.json.
 *
 * Exécute le VRAI code de l'image `api` (/app/src, /app/vendor) : méthodes publiques appelées directement,
 * méthodes privées par réflexion, TrelloImporter::import sur une base SQLite jetable dans /tmp du conteneur
 * (schéma créé par Doctrine SchemaTool, utilisateurs et tableaux de t0-cases.json insérés). Aucune règle n'est
 * recopiée à la main. Lancé par generate.sh : conteneur --network none, --read-only, sans variable d'environnement,
 * sans base de pile.
 *
 * Valeurs « maintenant » : toute date écrite dont l'instant tombe dans la fenêtre d'exécution de l'appel est
 * remplacée par la chaîne "<now>" (l'oracle ne peut pas figer l'horloge de PHP).
 *
 * Usage : php t0-oracle.php <dossier de l'oracle> <dossier de sortie> <id de l'image> <générateur>
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Entity\Board;
use App\Entity\BoardMember;
use App\Entity\User;
use App\Service\ActivityLogger;
use App\Service\TrelloFileTransfer;
use App\Service\TrelloImporter;
use Doctrine\DBAL\DriverManager;
use Doctrine\ORM\EntityManager;
use Doctrine\ORM\Mapping\UnderscoreNamingStrategy;
use Doctrine\ORM\ORMSetup;
use Doctrine\ORM\Tools\SchemaTool;

if ($argc !== 5) {
    fwrite(STDERR, "usage : php t0-oracle.php <oracle> <sortie> <id de l'image> <générateur>\n");
    exit(2);
}
[, $dir, $outDir, $imageId, $generator] = $argv;
if (date_default_timezone_get() !== 'Europe/Paris') {
    fwrite(STDERR, 'fuseau inattendu : ' . date_default_timezone_get() . "\n");
    exit(1);
}
$cases = json_decode(file_get_contents("$dir/t0-cases.json"), true, 512, JSON_THROW_ON_ERROR);

$GLOBALS['warnings'] = [];
set_error_handler(function (int $no, string $msg): bool {
    $GLOBALS['warnings'][] = $msg;
    return true;
});

function export(string $dir, string $file): array
{
    return json_decode(file_get_contents("$dir/$file"), true, 512, JSON_THROW_ON_ERROR);
}

/** Appelle $fn et rend {result|exception, warnings}. */
function call(callable $fn): array
{
    $GLOBALS['warnings'] = [];
    try {
        $out = ['result' => $fn()];
    } catch (\Throwable $e) {
        $out = ['exception' => get_class($e), 'message' => $e->getMessage()];
    }
    $out['warnings'] = count($GLOBALS['warnings']);
    return $out;
}

function nowWindow(callable $fn, int &$t0, int &$t1): mixed
{
    $t0 = time();
    $r = $fn();
    $t1 = time();
    return $r;
}

/** Heure murale écrite par Doctrine, ou "<now>" si elle tombe dans la fenêtre de l'appel. */
function wall(?string $v, int $t0, int $t1): ?string
{
    if ($v === null || !preg_match('/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/', $v)) {
        return $v;
    }
    $ts = (new DateTimeImmutable($v))->getTimestamp();
    return ($ts >= $t0 - 3 && $ts <= $t1 + 3) ? '<now>' : $v;
}

function entityManager(string $path): EntityManager
{
    $config = ORMSetup::createAttributeMetadataConfiguration(['/app/src/Entity'], true);
    $config->setNamingStrategy(new UnderscoreNamingStrategy(CASE_LOWER, true));
    $config->enableNativeLazyObjects(true);
    $config->setProxyDir('/tmp/proxies');
    $config->setProxyNamespace('OracleProxies');
    $conn = DriverManager::getConnection(['driver' => 'pdo_sqlite', 'path' => $path]);
    $em = new EntityManager($conn, $config);
    (new SchemaTool($em))->createSchema($em->getMetadataFactory()->getAllMetadata());
    return $em;
}

/** Importe $export pour l'utilisateur $cases['owner'] sur une base fraîche ; rend la projection. */
function runImport(array $cases, array $export): array
{
    $db = tempnam('/tmp', 'oracle') . '.db';
    $em = entityManager($db);
    $users = [];
    foreach ($cases['users'] as $u) {
        $user = (new User())->setEmail($u['email'])->setName($u['name'])->setPassword('x');
        $em->persist($user);
        $users[$u['id']] = $user;
    }
    $em->flush();
    foreach ($users as $id => $user) {
        if ($user->getId() !== $id) {
            throw new \LogicException('identifiant utilisateur inattendu');
        }
    }
    foreach ($cases['boards'] as $b) {
        $board = new Board($users[$b['owner']], $b['title']);
        foreach ($b['members'] as $m) {
            $board->addMember(new BoardMember($board, $users[$m], $m === $b['owner'] ? BoardMember::ROLE_OWNER : BoardMember::ROLE_MEMBER));
        }
        if (!empty($b['trashed'])) {
            $board->trash($users[$b['owner']]);
        }
        $em->persist($board);
    }
    $em->flush();
    $em->clear();

    $importer = new TrelloImporter($em, new ActivityLogger($em));
    $t0 = $t1 = 0;
    $result = nowWindow(fn () => $importer->import($export, $em->find(User::class, $cases['owner'])), $t0, $t1);
    $boardId = $result['board']->getId();
    $em->clear();
    $pdo = $em->getConnection()->getNativeConnection();
    $rows = fn (string $sql) => $pdo->query($sql)->fetchAll(PDO::FETCH_ASSOC);
    $clean = function (array $row, array $drop) use ($t0, $t1) {
        $out = [];
        foreach ($row as $k => $v) {
            if (in_array($k, $drop, true)) {
                continue;
            }
            $out[$k] = (str_ends_with($k, '_at') || $k === 'date' || $k === 'due_date') ? wall($v, $t0, $t1) : $v;
        }
        return $out;
    };

    $board = $clean($rows("SELECT * FROM board WHERE id = $boardId")[0], ['id']);
    $members = array_map(fn ($r) => $clean($r, ['id', 'board_id']), $rows("SELECT * FROM board_member WHERE board_id = $boardId ORDER BY id"));
    $labelRows = $rows("SELECT * FROM label WHERE board_id = $boardId ORDER BY id");
    $labelIndex = [];
    foreach ($labelRows as $i => $r) {
        $labelIndex[$r['id']] = $i;
    }
    $labels = array_map(fn ($r) => $clean($r, ['id', 'board_id']), $labelRows);
    $listRows = $rows("SELECT * FROM board_list WHERE board_id = $boardId ORDER BY id");
    $listIndex = [];
    foreach ($listRows as $r) {
        $listIndex[$r['id']] = (int) $r['position'];
    }
    $lists = array_map(fn ($r) => $clean($r, ['id', 'board_id']), $listRows);
    $cardRows = $rows("SELECT * FROM card WHERE board_id = $boardId ORDER BY id");
    $numberOf = [];
    foreach ($cardRows as $r) {
        $numberOf[$r['id']] = (int) $r['number'];
    }
    $cardLabels = [];
    foreach ($rows('SELECT * FROM card_label') as $r) {
        $cardLabels[$r['card_id']][] = $labelIndex[$r['label_id']];
    }
    $cardAssignees = [];
    foreach ($rows('SELECT * FROM card_assignee') as $r) {
        $cardAssignees[$r['card_id']][] = (int) $r['user_id'];
    }
    $rewriteIds = function (?string $text) use ($boardId, $numberOf): ?string {
        return $text === null ? null : preg_replace_callback('#/boards/(\d+)\?card=(\d+)#', fn ($m) => '/boards/@B?card=@C' . ($numberOf[(int) $m[2]] ?? 'inconnu'), $text);
    };
    $cards = [];
    foreach ($cardRows as $r) {
        $c = $clean($r, ['id', 'board_id', 'list_id']);
        $c['list'] = $listIndex[$r['list_id']];
        $c['description'] = $rewriteIds($c['description']);
        $l = $cardLabels[$r['id']] ?? [];
        sort($l);
        $a = $cardAssignees[$r['id']] ?? [];
        sort($a);
        $c['labels'] = $l;
        $c['assignees'] = $a;
        $cards[] = $c;
    }
    $checklist = array_map(fn ($r) => ['card' => $numberOf[$r['card_id']]] + $clean($r, ['id', 'card_id']), $rows('SELECT * FROM checklist_item ORDER BY id'));
    $comments = array_map(function ($r) use ($clean, $numberOf, $rewriteIds) {
        $c = ['card' => $numberOf[$r['card_id']]] + $clean($r, ['id', 'card_id']);
        $c['content'] = $rewriteIds($c['content']);
        return $c;
    }, $rows('SELECT * FROM comment ORDER BY id'));
    $activities = array_map(function ($r) use ($clean, $numberOf) {
        $c = ['card' => $numberOf[$r['card_id']]] + $clean($r, ['id', 'card_id']);
        $c['data'] = json_decode($c['data'], true);
        return $c;
    }, $rows('SELECT * FROM activity ORDER BY id'));
    $files = array_map(fn ($r) => ['card' => $numberOf[$r['card_id']]] + $clean($r, ['id', 'board_id', 'card_id']), $rows("SELECT * FROM trello_import_file WHERE board_id = $boardId ORDER BY id"));
    $report = $result['report'];
    return [
        'board' => $board, 'members' => $members, 'labels' => $labels, 'lists' => $lists, 'cards' => $cards,
        'checklist' => $checklist, 'comments' => $comments, 'activities' => $activities, 'files' => $files,
        'report' => $report,
    ];
}

$importer = (new ReflectionClass(TrelloImporter::class))->newInstanceWithoutConstructor();
$private = function (string $name) use ($importer) {
    $m = new ReflectionMethod(TrelloImporter::class, $name);
    return fn (...$args) => $m->invoke($importer, ...$args);
};
$results = [];

// ---- norm (O1)
$norm = $private('norm');
$results['norm'] = array_map(fn ($s) => ['input' => $s] + call(fn () => $norm($s)), $cases['norm']);

// ---- COLORS / BACKGROUNDS (O2)
$results['colors'] = [[
    'colors' => (new ReflectionClassConstant(TrelloImporter::class, 'COLORS'))->getValue(),
    'backgrounds' => (new ReflectionClassConstant(TrelloImporter::class, 'BACKGROUNDS'))->getValue(),
]];

// ---- dateFromId (O3)
$dateFromId = $private('dateFromId');
$results['date-from-id'] = array_map(function ($id) use ($dateFromId) {
    $t0 = time();
    $r = call(fn () => $dateFromId($id));
    $t1 = time();
    if (isset($r['result'])) {
        $d = $r['result'];
        $r['result'] = ['wall' => wall($d->format('Y-m-d H:i:s'), $t0, $t1), 'timestamp' => ($d->getTimestamp() >= $t0 - 3 && $d->getTimestamp() <= $t1 + 3) ? '<now>' : $d->getTimestamp(), 'offset' => $d->format('P')];
    }
    return ['input' => $id] + $r;
}, $cases['dateFromId']);

// ---- historyEntries (O4)
$history = $private('historyEntries');
$ref = export($dir, $cases['history']['memberNamesFrom']);
$memberNames = [];
foreach ($ref['members'] as $m) {
    $memberNames[$m['id']] = $m['fullName'] ?? $m['username'] ?? 'Membre Trello';
}
$actions = $cases['history']['extra'];
foreach ($cases['history']['exports'] as $f) {
    $actions = array_merge(export($dir, $f)['actions'], $actions);
}
$results['history'] = array_map(fn ($a) => ['action' => $a, 'memberNames' => $memberNames] + call(fn () => $history($a, $memberNames)), $actions);

// ---- isTrelloFileUrl (O5)
$results['file-url'] = array_map(fn ($u) => ['input' => $u, 'result' => TrelloFileTransfer::isTrelloFileUrl($u)], $cases['fileUrl']);

// ---- assertCredentials (O6)
$results['credentials'] = array_map(fn ($c) => ['key' => $c['key'], 'token' => $c['token']] + call(function () use ($c) {
    TrelloFileTransfer::assertCredentials($c['key'], $c['token']);
    return true;
}), $cases['credentials']);

// ---- réécriture des liens internes (O7), par le vrai import
$results['links'] = array_map(function ($text) use ($cases) {
    $cards = [];
    foreach ($cases['linkShortLinks'] as $short => $number) {
        $cards[] = ['id' => '5f0b9c1a' . str_pad((string) $number, 16, '0', STR_PAD_LEFT), 'idList' => 'l1', 'name' => "c$number", 'idShort' => $number, 'pos' => $number, 'shortLink' => $short];
    }
    $cards[] = ['id' => '5f0b9c1a' . 'ffffffffffffffff', 'idList' => 'l1', 'name' => 'porteuse', 'idShort' => 99, 'pos' => 99, 'desc' => $text];
    $export = ['name' => 'Liens', 'lists' => [['id' => 'l1', 'name' => 'L', 'pos' => 1]], 'cards' => $cards,
        'actions' => [['type' => 'commentCard', 'date' => '2025-01-01T00:00:00.000Z', 'idMemberCreator' => 'x', 'data' => ['card' => ['id' => $cards[count($cards) - 1]['id']], 'text' => $text]]]];
    $r = call(fn () => runImport($cases, $export));
    if (isset($r['result'])) {
        $carrier = array_values(array_filter($r['result']['cards'], fn ($c) => $c['number'] === 99))[0];
        $r['result'] = ['description' => $carrier['description'], 'comment' => $r['result']['comments'][0]['content'], 'cardLinks' => $r['result']['report']['cardLinks']];
    }
    return ['input' => $text] + $r;
}, $cases['links']);

// ---- projection de l'import complet (O8)
$results['import'] = array_map(function ($c) use ($dir, $cases) {
    $export = export($dir, $c['export']);
    return ['name' => $c['name'], 'export' => $c['export']] + call(fn () => runImport($cases, $export));
}, $cases['imports']);

$sources = [];
foreach (['src/Service/TrelloImporter.php', 'src/Service/TrelloFileTransfer.php', 'src/Controller/ImportController.php', 'src/Entity/TrelloImportFile.php', 'src/Service/ActivityLogger.php', 'composer.lock'] as $s) {
    $sources[$s] = hash_file('sha256', "/app/$s");
}
$header = [
    'generator' => $generator, 'image' => $imageId, 'php' => PHP_VERSION, 'timezone' => date_default_timezone_get(),
    'iconv' => ICONV_IMPL . ' ' . ICONV_VERSION, 'sources' => $sources,
    'doctrine-orm' => \Composer\InstalledVersions::getPrettyVersion('doctrine/orm'), 'doctrine-dbal' => \Composer\InstalledVersions::getPrettyVersion('doctrine/dbal'),
];
foreach ($results as $name => $list) {
    $json = json_encode(['header' => $header, 'results' => $list], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRESERVE_ZERO_FRACTION | JSON_PRETTY_PRINT | JSON_INVALID_UTF8_SUBSTITUTE);
    if ($json === false) {
        fwrite(STDERR, "encodage JSON impossible : $name\n");
        exit(1);
    }
    file_put_contents("$outDir/t0-$name.json", $json . "\n");
}
echo "ok\n";

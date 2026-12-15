<?php
/*
 * Oracle PHP de la tranche T0 de notification-service (notification-migration.md §4, liste FERMÉE O1 à O6).
 *
 * Exécute le VRAI code de Symfony et de ses bibliothèques présent dans l'image `api` (/app/src, /app/vendor) sur
 * les entrées de t0-cases.json. Lancé par generate.sh dans un conteneur jetable (`--network none`, `--read-only`,
 * sans variable d'environnement, sans base). Aucune règle n'est recopiée à la main : méthodes publiques appelées
 * directement, méthodes privées ou protégées par réflexion, entités créées par
 * ReflectionClass::newInstanceWithoutConstructor et remplies par réflexion ; les instructions non isolables (O2,
 * encodages et charge de test d'O3) sont EXTRAITES du fichier source de l'image par token_get_all (bornes
 * ci-dessous), puis évaluées avec les variables liées.
 *
 * Seul code écrit ici (hors harnais) : le déchiffrement RFC 8291 et la vérification ES256 d'O6, qui jouent le rôle
 * du navigateur et du service push.
 *
 * Usage : php t0-oracle.php <t0-cases.json> <dossier de sortie> <id de l'image> <générateur>
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\ApiController;
use App\Controller\PushController;
use App\Entity\Board;
use App\Entity\Card;
use App\Entity\Notification;
use App\Entity\PushSubscription;
use App\Entity\User;
use App\Repository\PushSubscriptionRepository;
use App\Service\Notifier;
use App\Service\Presenter;
use App\Service\PushSender;
use Doctrine\DBAL\Platforms\MariaDBPlatform;
use Doctrine\DBAL\Types\Type;
use Doctrine\DBAL\Types\Types;
use Doctrine\ORM\Decorator\EntityManagerDecorator;
use Minishlink\WebPush\Subscription;
use Minishlink\WebPush\VAPID;
use Psr\Log\NullLogger;
use Symfony\Component\HttpFoundation\JsonResponse;
use Symfony\Component\HttpFoundation\Request;

if ($argc !== 5) {
    fwrite(STDERR, "usage : php t0-oracle.php <t0-cases.json> <sortie> <id de l'image> <générateur>\n");
    exit(2);
}
[, $casesPath, $outDir, $imageId, $generator] = $argv;
if (date_default_timezone_get() !== 'Europe/Paris') {
    fwrite(STDERR, 'fuseau inattendu : ' . date_default_timezone_get() . "\n");
    exit(1);
}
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

function blank(string $class): object
{
    return (new ReflectionClass($class))->newInstanceWithoutConstructor();
}

function setProp(object $o, string $class, string $prop, mixed $value): void
{
    (new ReflectionProperty($class, $prop))->setValue($o, $value);
}

function user(int $id, string $name = 'U', string $email = 'u@exemple.test', string $color = '#000000'): User
{
    $u = blank(User::class);
    setProp($u, User::class, 'id', $id);
    setProp($u, User::class, 'name', $name);
    setProp($u, User::class, 'email', $email);
    setProp($u, User::class, 'avatarColor', $color);
    return $u;
}

function board(?array $b): ?Board
{
    if ($b === null) {
        return null;
    }
    $o = blank(Board::class);
    setProp($o, Board::class, 'id', $b['id']);
    setProp($o, Board::class, 'title', $b['title']);
    return $o;
}

function card(?int $id): ?Card
{
    if ($id === null) {
        return null;
    }
    $o = blank(Card::class);
    setProp($o, Card::class, 'id', $id);
    return $o;
}

/** Source d'une méthode, telle qu'écrite dans le fichier de l'image. */
function methodSource(string $class, string $method): string
{
    $m = new ReflectionMethod($class, $method);
    $lines = file($m->getFileName());
    return implode('', array_slice($lines, $m->getStartLine() - 1, $m->getEndLine() - $m->getStartLine() + 1));
}

/** Jetons PHP d'un fragment (sans la balise d'ouverture ajoutée). */
function tokens(string $source): array
{
    $t = token_get_all('<?php ' . $source);
    array_shift($t);
    return $t;
}

function text(array|string $token): string
{
    return is_array($token) ? $token[1] : $token;
}

/** Position du premier jeton égal à $needle à partir de $from. */
function find(array $tokens, string $needle, int $from = 0): int
{
    for ($i = $from; $i < count($tokens); $i++) {
        if (text($tokens[$i]) === $needle) {
            return $i;
        }
    }
    throw new RuntimeException("extraction impossible : « $needle » absent (signaler à BackAli)");
}

/** Expression équilibrée commençant au jeton ouvrant $open (« ( » ou « [ »), jetons extérieurs exclus. */
function balanced(array $tokens, int $open): string
{
    $depth = 0;
    $out = '';
    for ($i = $open; $i < count($tokens); $i++) {
        $s = text($tokens[$i]);
        if (in_array($s, ['(', '[', '{'], true)) {
            $depth++;
        } elseif (in_array($s, [')', ']', '}'], true)) {
            $depth--;
        }
        $out .= $s;
        if ($depth === 0) {
            return $out;
        }
    }
    throw new RuntimeException('expression non équilibrée');
}

// ------------------------------------------------------------------ en-tête

$sources = [
    'src/Service/Notifier.php', 'src/Service/PushSender.php', 'src/Controller/PushController.php',
    'src/Controller/NotificationController.php', 'src/Controller/InternalNotificationController.php',
    'src/Service/Presenter.php', 'src/Controller/ApiController.php', 'src/Entity/Notification.php',
    'src/Entity/PushSubscription.php', 'src/Entity/User.php', 'src/Entity/Board.php', 'src/Entity/Card.php',
    'composer.lock',
];
$hashes = [];
foreach ($sources as $s) {
    $hashes[$s] = hash_file('sha256', '/app/' . $s);
}
$lock = json_decode(file_get_contents('/app/composer.lock'), true, 512, JSON_THROW_ON_ERROR);
$versions = [];
foreach ($lock['packages'] as $p) {
    if (in_array($p['name'], ['minishlink/web-push', 'spomky-labs/base64url', 'web-token/jwt-library',
        'guzzlehttp/guzzle', 'guzzlehttp/psr7', 'doctrine/dbal'], true)) {
        $versions[$p['name']] = $p['version'];
    }
}
$header = [
    'generator' => $generator,
    'image' => $imageId,
    'php' => PHP_VERSION,
    'openssl' => OPENSSL_VERSION_TEXT,
    'versions' => $versions,
    'timezone' => date_default_timezone_get(),
    'sources' => $hashes,
];

function write(string $outDir, string $name, array $header, array $results, array $extra = []): void
{
    $doc = ['header' => $header] + $extra + ['results' => $results];
    file_put_contents(
        "$outDir/t0-$name.json",
        json_encode($doc, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_THROW_ON_ERROR) . "\n"
    );
    echo "$name : " . count($results) . " résultats\n";
}

// ------------------------------------------------------------------ O1 (liste blanche, parse_url) et O5 (hachage)

$o1 = [];
$o5 = [];
foreach ($cases['E'] as $c) {
    $e = dec($c['in']);
    $parts = parse_url($e);
    $o1[] = [
        'id' => $c['id'],
        'in' => enc($e),
        'value' => PushSender::isAllowedEndpoint($e),
        'parts' => $parts === false ? false : (object) enc($parts),
    ];
    $o5[] = ['id' => $c['id'], 'in' => enc($e), 'value' => PushSubscription::hash($e)];
}
write($outDir, 'endpoint', $header, $o1);
write($outDir, 'hash', $header, $o5);

// ------------------------------------------------------------------ O2 (règles de subscribe)

$subscribe = tokens(methodSource(PushController::class, 'subscribe'));
$from = find($subscribe, '$endpoint');
$last = find($subscribe, '$device', $from);
$to = find($subscribe, ';', $last);
$rules = implode('', array_map('text', array_slice($subscribe, $from, $to - $from + 1)));

$endpointExpr = [];
foreach (['unsubscribe', 'test'] as $method) {
    $t = tokens(methodSource(PushController::class, $method));
    $endpointExpr[$method] = substr(balanced($t, find($t, '(', find($t, 'findByEndpoint'))), 1, -1);
}

$body = new ReflectionMethod(ApiController::class, 'body');
$controller = blank(PushController::class);
$evaluate = Closure::bind(function (array $data) use ($rules) {
    eval('use App\Service\PushSender; use Symfony\Component\HttpKernel\Exception\BadRequestHttpException; ' . $rules);
    return ['endpoint' => $endpoint, 'p256dh' => $p256dh, 'auth' => $auth, 'device' => $device];
}, $controller, PushController::class);
$extractEndpoint = Closure::bind(function (Request $request, string $expr) {
    return eval('return ' . $expr . ';');
}, $controller, PushController::class);

$o2 = [];
foreach ($cases['K'] as $c) {
    $raw = dec($c['body']);
    $request = Request::create('/api/push/subscriptions', 'POST', content: $raw);
    $entry = ['id' => $c['id'], 'body' => enc($raw)];
    $entry += call(fn () => $evaluate($body->invoke($controller, $request)));
    foreach ($endpointExpr as $method => $expr) {
        $entry[$method] = call(fn () => $extractEndpoint($request, $expr));
    }
    $o2[] = $entry;
}
write($outDir, 'subscription', $header, $o2, ['extracted' => ['subscribe' => $rules] + $endpointExpr]);

// ------------------------------------------------------------------ O3 (charges utiles)

$em = new class () extends EntityManagerDecorator {
    public array $persisted = [];
    public function __construct() {}
    public function persist(object $object): void { $this->persisted[] = $object; }
    public function flush(): void {}
    public function remove(object $object): void {}
};
$sender = new PushSender($em, blank(PushSubscriptionRepository::class), new NullLogger(), 'cle-factice', 'cle-factice', '');
$queue = new ReflectionProperty(PushSender::class, 'queue');

$flush = tokens(methodSource(PushSender::class, 'flush'));
$at = find($flush, 'json_encode');
$flushEncode = 'json_encode' . balanced($flush, find($flush, '(', $at));
$sendNow = tokens(methodSource(PushSender::class, 'sendNow'));
$at = find($sendNow, 'json_encode');
$sendNowEncode = 'json_encode' . balanced($sendNow, find($sendNow, '(', $at));
$test = tokens(methodSource(PushController::class, 'test'));
$testLiteral = balanced($test, find($test, '[', find($test, 'sendNow')));

$o3 = [];
foreach ($cases['P'] as $c) {
    $em->persisted = [];
    $queue->setValue($sender, []);
    $recipients = array_map(fn ($id) => $id === null ? null : user($id), $c['recipients']);
    $actor = $c['actorId'] === null ? null : user($c['actorId']);
    $notifier = new Notifier($em, $sender);
    $entry = ['id' => $c['id'], 'in' => [
        'type' => $c['type'], 'message' => $c['message'], 'actorId' => $c['actorId'],
        'recipients' => $c['recipients'], 'board' => $c['board'], 'cardId' => $c['cardId'],
    ]];
    $entry += call(function () use ($notifier, $recipients, $actor, $c, $em, $queue, $sender, $flushEncode) {
        $notifier->notify($recipients, $actor, $c['type'], $c['message'], board($c['board']), card($c['cardId']));
        $queued = [];
        foreach ($queue->getValue($sender) as $item) {
            $json = eval('return ' . $flushEncode . ';');
            $queued[] = ['user' => $item['user'], 'json' => $json];
        }
        $notifications = array_map(fn (Notification $n) => [
            'recipient' => $n->getRecipient()->getId(),
            'actor' => $n->getActor()?->getId(),
            'type' => $n->getType(),
            'message' => $n->getMessage(),
            'boardId' => $n->getBoard()?->getId(),
            'cardId' => $n->getCard()?->getId(),
        ], $em->persisted);
        return ['queued' => $queued, 'notifications' => $notifications];
    });
    $o3[] = $entry;
}
$testEntry = ['id' => 'p-test', 'in' => ['test' => true]];
$testEntry += call(function () use ($testLiteral, $sendNowEncode) {
    $payload = eval('return ' . $testLiteral . ';');
    return ['queued' => [['json' => eval('return ' . $sendNowEncode . ';')]]];
});
$o3[] = $testEntry;
write($outDir, 'payload', $header, $o3, ['extracted' => [
    'flush' => $flushEncode, 'sendNow' => $sendNowEncode, 'test' => $testLiteral,
]]);

// ------------------------------------------------------------------ O4 (Presenter::notification)

$platform = new MariaDBPlatform();
$datetime = Type::getType(Types::DATETIME_IMMUTABLE);
$presenter = blank(Presenter::class);
$o4 = [];
foreach ($cases['R'] as $c) {
    $r = $c['row'];
    $entry = ['id' => $c['id'], 'in' => $r];
    $entry += call(function () use ($r, $platform, $datetime, $presenter) {
        $n = blank(Notification::class);
        setProp($n, Notification::class, 'id', $r['id']);
        setProp($n, Notification::class, 'type', $r['type']);
        setProp($n, Notification::class, 'message', $r['message']);
        setProp($n, Notification::class, 'read', (bool) $r['isRead']);
        setProp($n, Notification::class, 'createdAt', $datetime->convertToPHPValue($r['createdAt'], $platform));
        $a = $r['actor'];
        setProp($n, Notification::class, 'actor', $a === null ? null : user($a['id'], $a['name'], $a['email'], $a['avatarColor']));
        setProp($n, Notification::class, 'board', board($r['board']));
        setProp($n, Notification::class, 'card', card($r['cardId']));
        return (new JsonResponse($presenter->notification($n)))->getContent();
    });
    $o4[] = $entry;
}
write($outDir, 'presenter', $header, $o4);

// ------------------------------------------------------------------ O6 (Web Push : en-têtes, JWT, chiffrement)

function b64u(string $b): string
{
    return rtrim(strtr(base64_encode($b), '+/', '-_'), '=');
}

function unb64u(string $s): string
{
    return base64_decode(strtr($s, '-_', '+/'), true);
}

/** Clé publique PEM d'un point P-256 non compressé de 65 octets. */
function pem(string $point): string
{
    $der = hex2bin('3059301306072a8648ce3d020106082a8648ce3d030107034200') . $point;
    return "-----BEGIN PUBLIC KEY-----\n" . chunk_split(base64_encode($der), 64, "\n") . "-----END PUBLIC KEY-----\n";
}

/** Signature JOSE R‖S vers DER, pour openssl_verify. */
function der(string $raw): string
{
    $int = function (string $x): string {
        $x = ltrim($x, "\x00");
        if ($x === '' || ord($x[0]) > 0x7f) {
            $x = "\x00" . $x;
        }
        return "\x02" . chr(strlen($x)) . $x;
    };
    $body = $int(substr($raw, 0, 32)) . $int(substr($raw, 32, 32));
    return "\x30" . chr(strlen($body)) . $body;
}

$vapid = VAPID::createVapidKeys();
$browserKey = openssl_pkey_new(['private_key_type' => OPENSSL_KEYTYPE_EC, 'curve_name' => 'prime256v1']);
$d = openssl_pkey_get_details($browserKey)['ec'];
$uaPublic = "\x04" . str_pad($d['x'], 32, "\x00", STR_PAD_LEFT) . str_pad($d['y'], 32, "\x00", STR_PAD_LEFT);
$uaAuth = random_bytes(16);
$keys = [
    'notice' => 'clés de test générées par l\'oracle dans un conteneur jetable, sans usage',
    'syntheticVapidPublicKey' => $vapid['publicKey'],
    'syntheticVapidPrivateKey' => $vapid['privateKey'],
    'syntheticBrowserPublicKey' => b64u($uaPublic),
    'syntheticBrowserPrivateKey' => b64u(str_pad($d['d'], 32, "\x00", STR_PAD_LEFT)),
    'syntheticBrowserAuth' => b64u($uaAuth),
];
$offCurve = $uaPublic;
$offCurve[64] = chr(ord($offCurve[64]) ^ 1);
$badKeys = [
    'valid' => b64u($uaPublic),
    'short' => b64u(substr($uaPublic, 0, 40)),
    'compressed' => b64u("\x02" . substr($uaPublic, 1, 32)),
    'offcurve' => b64u($offCurve),
    'base64' => '!!!!',
];

$client = new ReflectionMethod(PushSender::class, 'client');
$o6 = [];
foreach ($cases['W'] as $c) {
    $payload = isset($c['size']) ? str_repeat('a', $c['size']) : $c['payload'];
    $p256dh = $badKeys[$c['keys']];
    $auth = b64u($uaAuth);
    $entry = ['id' => $c['id'], 'in' => [
        'endpoint' => $c['endpoint'], 'subject' => $c['subject'], 'payload' => base64_encode($payload),
        'p256dh' => $p256dh, 'auth' => $auth,
    ]];
    $entry += call(function () use ($c, $payload, $p256dh, $auth, $vapid, $client, $em, $browserKey, $uaPublic, $uaAuth) {
        $sender = new PushSender($em, blank(PushSubscriptionRepository::class), new NullLogger(),
            $vapid['publicKey'], $vapid['privateKey'], $c['subject']);
        $webPush = $client->invoke($sender);
        $webPush->queueNotification(new Subscription($c['endpoint'], $p256dh, $auth, 'aes128gcm'), $payload);
        $pending = (new ReflectionProperty($webPush, 'notifications'))->getValue($webPush);
        $before = time();
        $requests = (new ReflectionMethod($webPush, 'prepare'))->invoke($webPush, $pending);
        $after = time();
        $request = $requests[0];

        $headers = [];
        foreach (['Content-Type', 'Content-Encoding', 'Content-Length', 'TTL', 'Urgency', 'Authorization'] as $name) {
            $headers[$name] = $request->getHeaderLine($name);
        }
        $present = array_keys($request->getHeaders());

        preg_match('/^vapid t=([^.]+)\.([^.]+)\.([^,]+), k=(.+)$/', $headers['Authorization'], $m);
        $jwtHeader = unb64u($m[1]);
        $claims = unb64u($m[2]);
        $valid = 1 === openssl_verify("$m[1].$m[2]", der(unb64u($m[3])), pem(unb64u($vapid['publicKey'])), OPENSSL_ALGO_SHA256);
        $exp = json_decode($claims, true)['exp'];

        $body = (string) $request->getBody();
        $salt = substr($body, 0, 16);
        $rs = unpack('N', substr($body, 16, 4))[1];
        $idlen = ord($body[20]);
        $asPublic = substr($body, 21, $idlen);
        $cipher = substr($body, 21 + $idlen);
        $ecdh = str_pad(openssl_pkey_derive(pem($asPublic), $browserKey), 32, "\x00", STR_PAD_LEFT);
        $ikm = hash_hkdf('sha256', $ecdh, 32, "WebPush: info\x00" . $uaPublic . $asPublic, $uaAuth);
        $cek = hash_hkdf('sha256', $ikm, 16, "Content-Encoding: aes128gcm\x00", $salt);
        $nonce = hash_hkdf('sha256', $ikm, 12, "Content-Encoding: nonce\x00", $salt);
        $record = openssl_decrypt(substr($cipher, 0, -16), 'aes-128-gcm', $cek, OPENSSL_RAW_DATA, $nonce, substr($cipher, -16));
        if ($record === false) {
            throw new RuntimeException('déchiffrement impossible');
        }
        $plain = rtrim($record, "\x00");

        return [
            'url' => (string) $request->getUri(),
            'method' => $request->getMethod(),
            'headerNames' => $present,
            'headers' => $headers,
            'jwtHeader' => $jwtHeader,
            'jwtClaims' => $claims,
            'jwtSignatureValid' => $valid,
            'expMinusNow' => [$exp - $after, $exp - $before],
            'body' => base64_encode($body),
            'salt' => base64_encode($salt),
            'rs' => $rs,
            'idlen' => $idlen,
            'ephemeralPublicKey' => base64_encode($asPublic),
            'record' => base64_encode($record),
            'delimiter' => ord(substr($plain, -1)),
            'padding' => strlen($record) - strlen($plain),
            'plaintext' => base64_encode(substr($plain, 0, -1)),
        ];
    });
    $o6[] = $entry;
}
write($outDir, 'webpush', $header, $o6, ['keys' => $keys]);

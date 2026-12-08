<?php
/*
 * Oracle PHP de la tranche T4 (ordre de travail T4 §2 point 3, B-ADR-16 point 10) : exécute le VRAI code de Symfony
 * présent dans l'image `api` sur chaque entrée de t4-corpus.json :
 *   - ApiController::requireString (réflexion, max 100 000) ;
 *   - App\Service\RichText avec le nettoyeur construit comme rich-text-corpus/generate.php, à partir de
 *     /app/config/packages/html_sanitizer.yaml et de /app/vendor ;
 *   - CommentAttachments::collect réel : gestionnaire d'entités enregistreur (seul persist est appelé),
 *     AttachmentRepository dérivé dont namesByKey simule la collation utf8mb4_unicode_ci (rend les clés STOCKÉES
 *     égales sans casse aux clés demandées), Uploads réel sur un FileStorage factice (table du corpus), ActivityLogger
 *     réel ;
 *   - Notifier::notify réel avec un PushSender dérivé qui enregistre queue ;
 *   - Uploads::keyFromUrl réel (groupe url) ;
 *   - activity.data encodé par le vrai type `json` de Doctrine (MariaDBPlatform).
 * Les expressions propres au contrôleur (texte brut, preg_match_all, $mentionedIds, test du membre, sprintf du message,
 * destinataires) et la boucle de recherche des fichiers de CommentAttachments (dont collect ne rend pas la liste
 * « trouvée ») sont RECOPIÉES ci-dessous ; l'oracle vérifie d'abord que ces lignes sont présentes à l'identique dans
 * /app/src (sinon sortie 1), puis que les clés recopiées sont celles que le vrai collect passe à namesByKey.
 *
 * Lancé par t4-generate.sh dans un conteneur jetable de l'image `api` (`--network none`, sans variable
 * d'environnement, sans base). Écrit le JSON sur la sortie standard. Sortie déterministe.
 *
 * Usage : php t4-oracle.php <corpus.json> <id de l'image>
 *
 * Statuts : `ok`, `400:<message>` (BadRequestHttpException de Symfony), `500:<classe>` (toute autre exception).
 */

declare(strict_types=1);

require '/app/vendor/autoload.php';

use App\Controller\CardController;
use App\Entity\Activity;
use App\Entity\Attachment;
use App\Entity\Board;
use App\Entity\BoardList;
use App\Entity\BoardMember;
use App\Entity\Card;
use App\Entity\Comment;
use App\Entity\User;
use App\Repository\AttachmentRepository;
use App\Service\ActivityLogger;
use App\Service\CommentAttachments;
use App\Service\Notifier;
use App\Service\PushSender;
use App\Service\RichText;
use App\Service\Uploads;
use App\Storage\FileStorage;
use Doctrine\DBAL\Platforms\MariaDBPlatform;
use Doctrine\DBAL\Types\Type;
use Doctrine\ORM\Decorator\EntityManagerDecorator;
use Symfony\Component\HtmlSanitizer\HtmlSanitizer;
use Symfony\Component\HtmlSanitizer\HtmlSanitizerConfig;
use Symfony\Component\HttpFoundation\Response;
use Symfony\Component\HttpKernel\Exception\BadRequestHttpException;
use Symfony\Component\Yaml\Yaml;

if ($argc !== 3) {
    fwrite(STDERR, "usage : php t4-oracle.php <corpus.json> <id de l'image>\n");
    exit(2);
}
$corpusPath = $argv[1];
$imageId = $argv[2];
$corpus = json_decode(file_get_contents($corpusPath), true, 512, JSON_THROW_ON_ERROR);

// ------------------------------------------------------------------ lignes recopiées, vérifiées dans /app/src
$controllerLines = [
    "\$content = \$rich->clean(\$this->requireString(\$this->body(\$request), 'content', 100000))",
    "?? throw new BadRequestHttpException('Le commentaire est vide.');",
    "\$plain = trim(html_entity_decode(strip_tags(str_replace(['</p>', '<br>'], ' ', \$content))));",
    "\$recipients = [...\$card->getAssignees()->toArray(), \$card->getCreatedBy()];",
    "preg_match_all('/data-type=\"mention\"[^>]*data-id=\"(\\d+)\"|data-id=\"(\\d+)\"[^>]*data-type=\"mention\"/', \$content, \$m);",
    "\$mentionedIds = array_map('intval', array_filter([...\$m[1], ...\$m[2]]));",
    "foreach (\$card->getBoard()->getMemberUsers() as \$u) {",
    "if (in_array(\$u->getId(), \$mentionedIds, true) || false !== mb_stripos(\$plain, '@'.\$u->getName())) {",
    "\$notifier->notify(array_filter(\$recipients), \$me, 'card_comment',",
    "sprintf('%s a commenté « %s » : %s', \$me->getName(), \$card->getTitle(), mb_strimwidth(\$plain, 0, 80, '…')), \$card->getBoard(), \$card);",
];
$collectLines = [
    "\$doc = \\Dom\\HTMLDocument::createFromString('<!doctype html><html><body>'.\$comment->getContent().'</body></html>', LIBXML_NOERROR);",
    "foreach (\$doc->querySelectorAll('a[href], img[src]') as \$el) {",
    "\$isImg = 'IMG' === \$el->tagName;",
    "\$key = Uploads::keyFromUrl((string) \$el->getAttribute(\$isImg ? 'src' : 'href'));",
    "if (!\$key || isset(\$found[\$key])) {",
    "\$label = trim(\$isImg ? (string) \$el->getAttribute('alt') : \$el->textContent);",
    "\$label = trim(preg_replace('/^\\x{1F4CE}\\s*/u', '', \$label)); // \"📎 report.pdf\" → \"report.pdf\"",
    "\$found[\$key] = \$label ?: basename(\$key);",
    "foreach (array_slice(\$found, 0, 50, true) as \$key => \$name) {",
];
function requireLines(string $file, array $lines): void
{
    $source = file_get_contents($file);
    $trimmed = array_map('trim', explode("\n", $source));
    foreach ($lines as $line) {
        if (!in_array($line, $trimmed, true)) {
            fwrite(STDERR, "ligne absente de $file : $line\n");
            exit(1);
        }
    }
}
requireLines('/app/src/Controller/CardController.php', $controllerLines);
requireLines('/app/src/Service/CommentAttachments.php', $collectLines);

// ------------------------------------------------------------------ empreintes
$sources = [
    'src/Controller/CardController.php', 'src/Controller/ApiController.php', 'src/Service/CommentAttachments.php',
    'src/Service/Uploads.php', 'src/Service/RichText.php', 'src/Service/Notifier.php', 'src/Service/ActivityLogger.php',
    'src/Repository/AttachmentRepository.php', 'src/Entity/Comment.php', 'src/Entity/Attachment.php',
    'config/packages/html_sanitizer.yaml',
];
$hashes = [];
foreach ($sources as $s) {
    $hashes[$s] = hash_file('sha256', '/app/' . $s);
}

// ------------------------------------------------------------------ doubles
/** Gestionnaire d'entités : seul persist est appelé par CommentAttachments, ActivityLogger et Notifier. */
final class RecordingEntityManager extends EntityManagerDecorator
{
    /** @var list<object> */
    public array $persisted = [];

    public function persist(object $object): void
    {
        $this->persisted[] = $object;
    }
}

/** namesByKey selon la collation utf8mb4_unicode_ci : clés STOCKÉES égales sans casse aux clés demandées. */
final class CollationAttachmentRepository extends AttachmentRepository
{
    /** @var array<string, string> */
    public array $known = [];
    /** @var list<list<string>> */
    public array $calls = [];

    public function namesByKey(array $keys): array
    {
        $this->calls[] = array_values($keys);
        if (!$keys) {
            return [];
        }
        $out = [];
        foreach ($this->known as $stored => $name) {
            foreach ($keys as $asked) {
                if (mb_strtolower((string) $stored) === mb_strtolower((string) $asked)) {
                    $out[(string) $stored] = $name;
                }
            }
        }
        return $out;
    }
}

final class TableFileStorage implements FileStorage
{
    /** @var list<string> */
    public array $infoCalls = [];

    public function __construct(private array $objects) {}

    public function info(string $key): ?array
    {
        $this->infoCalls[] = $key;
        $o = $this->objects[$key] ?? null;
        return null === $o ? null : ['size' => (int) $o['size'], 'type' => (string) $o['type']];
    }

    public function put(string $key, string $localPath, string $mimeType): void { throw new LogicException('put'); }
    public function exists(string $key): bool { return isset($this->objects[$key]); }
    public function delete(string $key): void { throw new LogicException('delete'); }
    public function deleteMany(array $keys): void { throw new LogicException('deleteMany'); }
    public function download(string $key, string $localPath): void { throw new LogicException('download'); }
    public function readStream(string $key) { throw new LogicException('readStream'); }
    public function respond(string $key, string $filename, bool $inline, string $contentType): Response { throw new LogicException('respond'); }
    public function describe(): string { return 'oracle'; }
}

final class RecordingPushSender extends PushSender
{
    /** @var list<array{user: int, payload: array}> */
    public array $queued = [];

    public function queue(User $user, array $payload): void
    {
        $this->queued[] = ['user' => (int) $user->getId(), 'payload' => $payload];
    }
}

function withoutConstructor(string $class): object
{
    return (new ReflectionClass($class))->newInstanceWithoutConstructor();
}

function setId(object $entity, int $id): void
{
    (new ReflectionProperty($entity::class, 'id'))->setValue($entity, $id);
}

// ------------------------------------------------------------------ nettoyeur app.rich_text (comme generate.php)
$yaml = Yaml::parseFile('/app/config/packages/html_sanitizer.yaml');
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
$rich = new RichText(new HtmlSanitizer($config));

$platform = new MariaDBPlatform();
$jsonType = Type::getType('json');
$controller = withoutConstructor(CardController::class);
$requireString = new ReflectionMethod(CardController::class, 'requireString');

$warnings = [];
set_error_handler(function (int $no, string $msg) use (&$warnings): bool {
    $warnings[] = $msg;
    return true;
});

function status(Throwable $e): string
{
    return $e instanceof BadRequestHttpException ? '400:' . $e->getMessage() : '500:' . get_class($e);
}

/** Valeur ou, au-delà de 4 096 octets, empreinte et nombre de points de code. */
function described(array &$out, string $field, ?string $value): void
{
    if (null !== $value && strlen($value) > 4096) {
        $out[$field . 'Sha256'] = hash('sha256', $value);
        $out[$field . 'CodePoints'] = mb_strlen($value, 'UTF-8');
        $out[$field . 'Bytes'] = strlen($value);
    } else {
        $out[$field] = $value;
    }
}

/** Copie des lignes 27-37 de CommentAttachments::collect (vérifiées plus haut) : toutes les clés trouvées. */
function foundFiles(string $content): array
{
    $found = [];
    $doc = \Dom\HTMLDocument::createFromString('<!doctype html><html><body>'.$content.'</body></html>', LIBXML_NOERROR);
    foreach ($doc->querySelectorAll('a[href], img[src]') as $el) {
        $isImg = 'IMG' === $el->tagName;
        $key = Uploads::keyFromUrl((string) $el->getAttribute($isImg ? 'src' : 'href'));
        if (!$key || isset($found[$key])) {
            continue;
        }
        $label = trim($isImg ? (string) $el->getAttribute('alt') : $el->textContent);
        $label = trim(preg_replace('/^\x{1F4CE}\s*/u', '', $label)); // "📎 report.pdf" → "report.pdf"
        $found[$key] = $label ?: basename($key);
    }
    return $found;
}

$ctx = $corpus['context'];
$results = [];
foreach ($corpus['entries'] as $entry) {
    $warnings = [];
    $out = ['id' => $entry['id'], 'group' => $entry['group']];
    if ('url' === $entry['group']) {
        $out['url'] = $entry['url'];
        $out['key'] = Uploads::keyFromUrl($entry['url']);
        if ($warnings) {
            $out['warnings'] = $warnings;
        }
        $results[] = $out;
        continue;
    }
    $context = array_merge($ctx, $entry['context'] ?? []);

    // Entités du contexte (neuves pour chaque entrée)
    $users = [];
    foreach ($context['members'] as $m) {
        $u = (new User())->setEmail('u' . $m['id'] . '@exemple.test')->setName($m['name']);
        setId($u, $m['id']);
        $users[$m['id']] = $u;
    }
    $me = $users[$context['authorId']];
    $board = new Board($users[1], $context['board']['title']);
    setId($board, $context['board']['id']);
    foreach ($context['members'] as $m) {
        $board->addMember(new BoardMember($board, $users[$m['id']], 1 === $m['id'] ? BoardMember::ROLE_OWNER : BoardMember::ROLE_MEMBER));
    }
    $list = new BoardList($board, 'Liste', 0);
    $creator = null === $context['creatorId'] ? null : $users[$context['creatorId']];
    $card = new Card($list, $context['card']['title'], 0, $creator, $context['card']['number']);
    setId($card, $context['card']['id']);
    foreach ($context['assigneeIds'] as $a) {
        $card->getAssignees()->add($users[$a]);
    }

    $em = withoutConstructor(RecordingEntityManager::class);
    $repo = withoutConstructor(CollationAttachmentRepository::class);
    $repo->known = $context['knownKeys'];
    $storage = new TableFileStorage($context['storage']);
    $files = new CommentAttachments($em, $repo, new Uploads($storage), new ActivityLogger($em));
    $push = withoutConstructor(RecordingPushSender::class);
    $notifier = new Notifier($em, $push);

    if (isset($entry['contentRepeat'])) {
        $r = $entry['contentRepeat'];
        $data = ['content' => $r['prefix'] . str_repeat($r['unit'], $r['count']) . $r['suffix']];
    } elseif (!empty($entry['absent'])) {
        $data = [];
    } else {
        $data = ['content' => $entry['content']];
    }
    try {
        $required = $requireString->invoke($controller, $data, 'content', 100000);
        $out['isHtml'] = RichText::isHtml($required);
        $content = $rich->clean($required)
            ?? throw new BadRequestHttpException('Le commentaire est vide.');
        $plain = trim(html_entity_decode(strip_tags(str_replace(['</p>', '<br>'], ' ', $content))));
        $comment = new Comment($card, $me, $content);
        setId($comment, 500);
        $em->persist($comment);
        $card->getComments()->add($comment);

        $found = foundFiles($content);
        $created = $files->collect($comment);
        $asked = $repo->calls ? $repo->calls[0] : [];
        if ($found && array_keys($found) !== $asked) {
            fwrite(STDERR, $entry['id'] . " : clés recopiées différentes de celles de collect\n");
            exit(1);
        }

        $recipients = [...$card->getAssignees()->toArray(), $card->getCreatedBy()];
        preg_match_all('/data-type="mention"[^>]*data-id="(\d+)"|data-id="(\d+)"[^>]*data-type="mention"/', $content, $m);
        $mentionedIds = array_map('intval', array_filter([...$m[1], ...$m[2]]));
        $textMatched = [];
        foreach ($card->getBoard()->getMemberUsers() as $u) {
            if (false !== mb_stripos($plain, '@'.$u->getName())) {
                $textMatched[] = $u->getId();
            }
            if (in_array($u->getId(), $mentionedIds, true) || false !== mb_stripos($plain, '@'.$u->getName())) {
                $recipients[] = $u;
            }
        }
        $message = sprintf('%s a commenté « %s » : %s', $me->getName(), $card->getTitle(), mb_strimwidth($plain, 0, 80, '…'));
        $notifier->notify(array_filter($recipients), $me, 'card_comment', $message, $card->getBoard(), $card);

        $activities = array_values(array_filter($em->persisted, fn ($o) => $o instanceof Activity));
        $createdOut = [];
        foreach ($created as $i => $a) {
            /** @var Attachment $a */
            $act = $activities[$i];
            if ('attachment' !== $act->getType()) {
                fwrite(STDERR, $entry['id'] . " : activité inattendue\n");
                exit(1);
            }
            $createdOut[] = [
                'key' => $a->getStorageKey(),
                'name' => $a->getName(),
                'type' => $a->getMimeType(),
                'size' => $a->getSize(),
                'activityData' => $jsonType->convertToDatabaseValue($act->getData(), $platform),
            ];
        }
        if (count($activities) !== count($created)) {
            fwrite(STDERR, $entry['id'] . " : nombre d'activités inattendu\n");
            exit(1);
        }

        $out['status'] = 'ok';
        described($out, 'content', $content);
        described($out, 'plain', $plain);
        $out['message'] = $message;
        $out['chipIds'] = array_values($mentionedIds);
        $out['textMatchedMemberIds'] = $textMatched;
        $out['recipientIds'] = array_column($push->queued, 'user');
        $out['push'] = $push->queued ? [
            'title' => $push->queued[0]['payload']['title'],
            'url' => $push->queued[0]['payload']['url'],
            'tag' => $push->queued[0]['payload']['tag'],
        ] : null;
        $foundOut = [];
        foreach ($found as $k => $n) {
            $foundOut[] = ['key' => (string) $k, 'name' => (string) $n];
        }
        $out['files'] = ['found' => $foundOut, 'inspected' => $storage->infoCalls, 'created' => $createdOut];
    } catch (Throwable $e) {
        $out['status'] = status($e);
    }
    if ($warnings) {
        $out['warnings'] = $warnings;
    }
    $results[] = $out;
}
restore_error_handler();

$header = [
    'generator' => 'services/board-service/src/test/resources/php-oracle/t4-generate.sh',
    'image' => $imageId,
    'php' => PHP_VERSION,
    'mbstring' => phpversion('mbstring'),
    'dom' => phpversion('dom'),
    'libxml' => LIBXML_DOTTED_VERSION,
    'pcre' => PCRE_VERSION,
    'htmlSanitizer' => Composer\InstalledVersions::getPrettyVersion('symfony/html-sanitizer'),
    'doctrineDbal' => Composer\InstalledVersions::getPrettyVersion('doctrine/dbal'),
    'timezone' => date_default_timezone_get(),
    'sources' => $hashes,
    'oracleSha256' => hash_file('sha256', __FILE__),
    'corpusSha256' => hash_file('sha256', $corpusPath),
];
$document = ['header' => $header, 'context' => $ctx, 'entries' => $results];
echo json_encode($document, JSON_THROW_ON_ERROR | JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES), "\n";

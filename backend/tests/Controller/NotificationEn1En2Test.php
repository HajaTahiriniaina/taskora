<?php

namespace App\Tests\Controller;

use App\Entity\Board;
use App\Entity\BoardList;
use App\Entity\BoardMember;
use App\Entity\Card;
use App\Entity\Notification;
use App\Entity\User;
use App\Tests\Support\ApiTestCase;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;

/**
 * SC-NOTIF-022 — correction EN1 / EN2 (décision D-NOTIF-7) sur POST /api/notifications/{id}/read
 * et DELETE /api/notifications/{id} :
 *  - EN1 : le destinataire d'une notification SANS carte (board_invite, member_joined,
 *    member_removed) la marque lue (200, "read": true) ou la supprime (204), sans 500 ;
 *  - EN2 : la notification d'un autre (avec ou sans carte) répond 404 « Ressource introuvable. »,
 *    identique à un id inexistant (aucune fuite d'existence), sans modification de la ligne.
 * Hors périmètre : EN3 (corbeille) et EN4 (id non numérique).
 */
final class NotificationEn1En2Test extends ApiTestCase
{
    private const MISSING = 999999;
    private const NOT_FOUND = '{"error":"Ressource introuvable."}';

    private User $alice;
    private User $bob;
    private User $carla;
    private Card $card;
    private Board $board;

    protected function setUp(): void
    {
        parent::setUp();
        $this->alice = $this->user('alice@exemple.test', 'Alice');
        $this->bob = $this->user('bob@exemple.test', 'Bob');
        $this->carla = $this->user('carla@exemple.test', 'Carla');
        $this->board = $this->board($this->alice, 'Lancement');
        $this->board->addMember(new BoardMember($this->board, $this->bob));
        $list = new BoardList($this->board, 'À faire', 0);
        $this->card = new Card($list, 'Carte', 0, $this->alice, 1);
        $this->em->persist($list);
        $this->em->persist($this->card);
        $this->em->flush();
    }

    private function notify(User $recipient, string $type, bool $withCard): int
    {
        $n = new Notification($recipient, $this->alice, $type, 'Message de test', $this->board, $withCard ? $this->card : null);
        $this->em->persist($n);
        $this->em->flush();

        return (int) $n->getId();
    }

    /** @return array{0:int,1:string,2:string} statut, corps brut, Content-Type */
    private function raw(string $method, string $path, User $as): array
    {
        $this->api($method, $path, $as);
        $r = $this->client->getResponse();

        return [$r->getStatusCode(), (string) $r->getContent(), (string) $r->headers->get('Content-Type')];
    }

    private function row(int $id): ?array
    {
        $row = $this->em->getConnection()->fetchAssociative('SELECT id, is_read FROM notification WHERE id = ?', [$id]);

        return false === $row ? null : ['id' => (int) $row['id'], 'is_read' => (int) $row['is_read']];
    }

    /** @return iterable<string, array{string}> */
    public static function typesWithoutCard(): iterable
    {
        yield 'board_invite' => ['board_invite'];
        yield 'member_joined' => ['member_joined'];
        yield 'member_removed' => ['member_removed'];
    }

    #[DataProvider('typesWithoutCard')]
    #[TestDox('SC-NOTIF-022 / EN1 — destinataire : read d\'une notification sans carte ($type) → 200, read true, is_read = 1')]
    public function testRecipientMarksCardlessNotificationRead(string $type): void
    {
        $id = $this->notify($this->bob, $type, false);

        [$status, $json] = $this->api('POST', "/api/notifications/$id/read", $this->bob);

        self::assertSame(200, $status, json_encode($json));
        self::assertIsArray($json);
        self::assertTrue($json['read'] ?? null, 'corps : read true');
        self::assertSame(1, $this->countSql('SELECT is_read FROM notification WHERE id = ?', [$id]));
    }

    #[DataProvider('typesWithoutCard')]
    #[TestDox('SC-NOTIF-022 / EN1 — destinataire : DELETE d\'une notification sans carte ($type) → 204, ligne supprimée')]
    public function testRecipientDeletesCardlessNotification(string $type): void
    {
        $id = $this->notify($this->bob, $type, false);

        [$status] = $this->api('DELETE', "/api/notifications/$id", $this->bob);

        self::assertSame(204, $status);
        self::assertNull($this->row($id));
    }

    #[TestDox('SC-NOTIF-022 / EN1+EN2 — autre compte : read et DELETE sur une notification sans carte → 404 exact, ligne inchangée')]
    public function testOtherUserOnCardlessNotification(): void
    {
        $id = $this->notify($this->bob, 'board_invite', false);

        foreach ([['POST', "/api/notifications/$id/read"], ['DELETE', "/api/notifications/$id"]] as [$method, $path]) {
            [$status, $body] = $this->raw($method, $path, $this->carla);
            self::assertSame(404, $status, "$method $path : $body");
            self::assertSame(self::NOT_FOUND, $body, "$method $path");
        }
        self::assertSame(['id' => $id, 'is_read' => 0], $this->row($id));
    }

    #[TestDox('SC-NOTIF-022 / EN2 — autre compte : read et DELETE sur une notification avec carte → 404 exact, ligne inchangée')]
    public function testOtherUserOnNotificationWithCard(): void
    {
        $id = $this->notify($this->bob, 'card_assigned', true);

        foreach ([['POST', "/api/notifications/$id/read"], ['DELETE', "/api/notifications/$id"]] as [$method, $path]) {
            [$status, $body] = $this->raw($method, $path, $this->carla);
            self::assertSame(404, $status, "$method $path : $body");
            self::assertSame(self::NOT_FOUND, $body, "$method $path");
        }
        self::assertSame(['id' => $id, 'is_read' => 0], $this->row($id));
    }

    /** @return iterable<string, array{string, bool}> */
    public static function otherUserCases(): iterable
    {
        foreach (['POST' => '/read', 'DELETE' => ''] as $method => $suffix) {
            yield "$method sans carte" => [$method.'|'.$suffix, false];
            yield "$method avec carte" => [$method.'|'.$suffix, true];
        }
    }

    #[DataProvider('otherUserCases')]
    #[TestDox('SC-NOTIF-022 / EN2 — pas de fuite d\'existence : notification d\'un autre ≡ id inexistant (statut, corps, Content-Type) : $route')]
    public function testOtherUserIndistinguishableFromMissing(string $route, bool $withCard): void
    {
        [$method, $suffix] = explode('|', $route);
        $id = $this->notify($this->bob, $withCard ? 'card_assigned' : 'board_invite', $withCard);

        $other = $this->raw($method, "/api/notifications/$id$suffix", $this->carla);
        $missing = $this->raw($method, '/api/notifications/'.self::MISSING.$suffix, $this->carla);

        self::assertSame(404, $other[0], $other[1]);
        self::assertSame($missing, $other, 'notification d\'un autre ≡ inexistante');
        self::assertSame(['id' => $id, 'is_read' => 0], $this->row($id));
    }

    #[TestDox('SC-NOTIF-022 / EN1 — témoin : destinataire d\'une notification avec carte → read 200 (read true), DELETE 204')]
    public function testRecipientWithCardRegressionWitness(): void
    {
        $id = $this->notify($this->bob, 'card_assigned', true);
        [$status, $json] = $this->api('POST', "/api/notifications/$id/read", $this->bob);
        self::assertSame(200, $status, json_encode($json));
        self::assertTrue($json['read'] ?? null);

        [$status] = $this->api('DELETE', "/api/notifications/$id", $this->bob);
        self::assertSame(204, $status);
        self::assertNull($this->row($id));
    }
}

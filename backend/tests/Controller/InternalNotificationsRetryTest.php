<?php

namespace App\Tests\Controller;

use App\Entity\Board;
use App\Entity\BoardList;
use App\Entity\Card;
use App\Entity\User;
use App\Tests\Support\ApiTestCase;
use Doctrine\DBAL\Connection;
use Doctrine\DBAL\DriverManager;
use Doctrine\ORM\Event\PreFlushEventArgs;
use Doctrine\ORM\Events;
use PHPUnit\Framework\Attributes\TestDox;

/**
 * SC-BOARD-025 — POST /internal/notifications rejoué dans la même requête sur conflit transitoire
 * (CI e2e C4, run 48059392034) : sous l'isolation par instantané de MariaDB 11.8, l'INSERT notification
 * vérifie sa clé étrangère vers une ligne board modifiée par board-service depuis l'ouverture de
 * l'instantané → 1020 (ou 1213). Décision : 3 essais au plus, EntityManager réinitialisé, push mis en
 * file une seule fois, 500 seulement après épuisement ; reçu déjà présent → 200 {created: 0}.
 *
 * Injection (sans configuration de test) : déclencheur BEFORE INSERT ON notification qui lève
 * SIGNAL … MYSQL_ERRNO = 1020 ou 1213 (DBAL convertit par code en DeadlockException). Les essais sont
 * comptés dans une table MyISAM (non transactionnelle : survit aux annulations). Le dernier test
 * reproduit la 1020 réelle par une seconde connexion DBAL qui met à jour la ligne board.
 */
final class InternalNotificationsRetryTest extends ApiTestCase
{
    private const URL = '/internal/notifications';
    private const EVENT = '7a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d';
    private const MAX_ATTEMPTS = 3;

    private User $alice;
    private User $carla;
    private User $dora;
    private Board $board;
    private Card $card;
    private ?Connection $concurrent = null;

    protected function setUp(): void
    {
        parent::setUp();
        $this->alice = $this->user('alice@exemple.test', 'Alice Martin');
        $this->carla = $this->user('carla@exemple.test', 'Carla');
        $this->dora = $this->user('dora@exemple.test', 'Dora');
        $this->board = $this->board($this->alice, 'Lancement produit');
        $list = new BoardList($this->board, 'À faire', 0);
        $this->card = new Card($list, 'Carte', 0, $this->alice, 1);
        $this->em->persist($list);
        $this->em->persist($this->card);
        $this->em->flush();
        // Table d'essais non transactionnelle : une ligne par INSERT notification tenté.
        $this->em->getConnection()->executeStatement('CREATE TABLE it_attempt (id INT AUTO_INCREMENT PRIMARY KEY) ENGINE=MyISAM');
    }

    protected function tearDown(): void
    {
        $connection = $this->em->getConnection();
        $connection->executeStatement('DROP TRIGGER IF EXISTS it_conflict_notification');
        $connection->executeStatement('DROP TABLE IF EXISTS it_attempt, it_conflict');
        if (null !== $this->concurrent) {
            $this->concurrent->close();
            $this->concurrent = null;
        }
        parent::tearDown();
    }

    /**
     * Conflit simulé sur l'INSERT notification : les $times premiers INSERT échouent (null = tous).
     */
    private function injectConflict(int $errno, ?int $times): void
    {
        $connection = $this->em->getConnection();
        $connection->executeStatement('CREATE TABLE it_conflict (remaining INT NOT NULL) ENGINE=MyISAM');
        $connection->executeStatement('INSERT INTO it_conflict (remaining) VALUES (?)', [$times ?? 1000000]);
        $state = 1213 === $errno ? '40001' : 'HY000';
        $text = 1213 === $errno
            ? 'Deadlock found when trying to get lock; try restarting transaction'
            : "Record has changed since last read in table 'notification'; try restarting transaction";
        $connection->executeStatement(sprintf(
            "CREATE TRIGGER it_conflict_notification BEFORE INSERT ON notification FOR EACH ROW BEGIN
                INSERT INTO it_attempt (id) VALUES (NULL);
                IF (SELECT remaining FROM it_conflict) > 0 THEN
                    UPDATE it_conflict SET remaining = remaining - 1;
                    SIGNAL SQLSTATE '%s' SET MYSQL_ERRNO = %d, MESSAGE_TEXT = '%s';
                END IF;
            END",
            $state, $errno, str_replace("'", "''", $text),
        ));
    }

    /** Compteur de notifications tentées, sans déclencheur de conflit (concurrence réelle). */
    private function countAttemptsOnly(): void
    {
        $this->em->getConnection()->executeStatement(
            'CREATE TRIGGER it_conflict_notification BEFORE INSERT ON notification FOR EACH ROW INSERT INTO it_attempt (id) VALUES (NULL)'
        );
    }

    /** @return array{0: int, 1: mixed} */
    private function post(array $body): array
    {
        $this->em->clear(); // requête réelle : EntityManager neuf, carte d'identité vide
        $this->resetPushes();
        [$status, $json] = $this->api('POST', self::URL, null, json_encode($body, JSON_UNESCAPED_UNICODE), ['X-Internal-Secret' => self::BOARD_SECRET]);

        return [$status, $json];
    }

    private function body(array $overrides = []): array
    {
        return array_merge([
            'eventId' => self::EVENT,
            'type' => 'member_joined',
            'actorId' => $this->alice->getId(),
            'recipientIds' => [$this->carla->getId(), $this->dora->getId()],
            'message' => 'Dora a rejoint le tableau « Lancement produit »',
            'boardId' => $this->board->getId(),
        ], $overrides);
    }

    private function notificationCount(): int
    {
        return $this->countSql('SELECT COUNT(*) FROM notification');
    }

    /** @return list<int> destinataires des notifications enregistrées, triés */
    private function notifiedRecipients(): array
    {
        $ids = array_map('intval', $this->em->getConnection()->fetchFirstColumn('SELECT recipient_id FROM notification'));
        sort($ids);

        return $ids;
    }

    private function receiptCount(): int
    {
        return $this->countSql('SELECT COUNT(*) FROM internal_event_receipt WHERE event_id = ?', [self::EVENT]);
    }

    private function attempts(): int
    {
        return $this->countSql('SELECT COUNT(*) FROM it_attempt');
    }

    /** @return list<int> destinataires des pushs mis en file, triés */
    private function pushedUsers(): array
    {
        $users = array_column($this->pushed, 'user');
        sort($users);

        return $users;
    }

    /** @return list<int> */
    private function expectedRecipients(): array
    {
        $ids = [$this->carla->getId(), $this->dora->getId()];
        sort($ids);

        return $ids;
    }

    private function assertCreatedOnceAfterRetry(int $status, mixed $json, string $label): void
    {
        self::assertSame(0, $this->countSql('SELECT remaining FROM it_conflict'), $label.' : le conflit a bien été levé');
        self::assertSame([200, ['created' => 2]], [$status, $json], $label.' : transaction rejouée dans la même requête');
        self::assertSame(2, $this->notificationCount(), $label.' : notifications créées une seule fois');
        self::assertSame($this->expectedRecipients(), $this->notifiedRecipients());
        self::assertSame(1, $this->receiptCount(), $label.' : reçu écrit');
        self::assertSame($this->expectedRecipients(), $this->pushedUsers(), $label.' : un seul push par destinataire (aucun push de l\'essai annulé)');
    }

    #[TestDox('SC-BOARD-025 — conflit d\'instantané 1020 au premier flush → rejoué : 200 {created: 2}, notifications et reçu une fois, un push par destinataire')]
    public function testRetriesOnSnapshotConflict1020(): void
    {
        $this->injectConflict(1020, 1);
        [$status, $json] = $this->post($this->body());
        $this->assertCreatedOnceAfterRetry($status, $json, '1020');
    }

    #[TestDox('SC-BOARD-025 — interblocage 1213 au premier flush → rejoué : 200 {created: 2}, notifications et reçu une fois, un push par destinataire')]
    public function testRetriesOnDeadlock1213(): void
    {
        $this->injectConflict(1213, 1);
        [$status, $json] = $this->post($this->body());
        $this->assertCreatedOnceAfterRetry($status, $json, '1213');
    }

    #[TestDox('SC-BOARD-025 — conflit 1020 à chaque essai → 500 après 3 essais, ni notification ni reçu, aucun push')]
    public function testGivesUpAfterThreeAttempts(): void
    {
        $this->injectConflict(1020, null);
        [$status, $json] = $this->post($this->body());
        self::assertSame(self::MAX_ATTEMPTS, $this->attempts(), 'exactement 3 essais (un INSERT notification tenté par essai)');
        self::assertSame([500, ['error' => 'Erreur interne du serveur.']], [$status, $json]);
        self::assertSame(0, $this->notificationCount(), 'aucune notification');
        self::assertSame(0, $this->receiptCount(), 'aucun reçu : board-service pourra rejouer');
        self::assertSame([], $this->pushed, 'aucun push');
    }

    #[TestDox('SC-BOARD-025 — non-régression : reçu déjà présent → 200 {created: 0}, aucune écriture, aucun push')]
    public function testReceiptAlreadyPresent(): void
    {
        $this->em->getConnection()->executeStatement(
            'INSERT INTO internal_event_receipt (event_id, type, received_at) VALUES (?, ?, ?)',
            [self::EVENT, 'NotificationRequested', (new \DateTimeImmutable())->format('Y-m-d H:i:s')],
        );
        $this->injectConflict(1020, null);
        [$status, $json] = $this->post($this->body());
        self::assertSame([200, ['created' => 0]], [$status, $json]);
        self::assertSame(0, $this->attempts(), 'aucun INSERT notification tenté');
        self::assertSame(0, $this->notificationCount());
        self::assertSame(1, $this->receiptCount());
        self::assertSame([], $this->pushed);
    }

    #[TestDox('SC-BOARD-025 — non-régression : conflit 1020 pendant qu\'une livraison concurrente valide le même reçu → 200 {created: 0}, aucun push')]
    public function testConflictWithConcurrentReceipt(): void
    {
        $this->concurrent = DriverManager::getConnection($this->em->getConnection()->getParams());
        $listener = $this->onFirstPreFlush(function (Connection $c): void {
            $c->executeStatement(
                'INSERT INTO internal_event_receipt (event_id, type, received_at) VALUES (?, ?, ?)',
                [self::EVENT, 'NotificationRequested', (new \DateTimeImmutable())->format('Y-m-d H:i:s')],
            );
        });
        $this->injectConflict(1020, 1);
        try {
            [$status, $json] = $this->post($this->body());
        } finally {
            $this->em->getEventManager()->removeEventListener([Events::preFlush], $listener);
        }
        self::assertTrue($listener->fired, 'la livraison concurrente a eu lieu pendant la transaction');
        self::assertSame([200, ['created' => 0]], [$status, $json]);
        self::assertSame(0, $this->notificationCount());
        self::assertSame(1, $this->receiptCount(), 'un seul reçu, celui de la livraison concurrente');
        self::assertSame([], $this->pushed);
    }

    #[TestDox('SC-BOARD-025 — concurrence réelle : board mis à jour par une autre connexion pendant la transaction (1020 de MariaDB 11.8) → rejoué : 200 {created: 2}, un push par destinataire')]
    public function testRealSnapshotConflictOnBoardUpdate(): void
    {
        $connection = $this->em->getConnection();
        $snapshot = $connection->fetchOne("SHOW VARIABLES LIKE 'innodb_snapshot_isolation'");
        if (false === $snapshot) {
            self::markTestSkipped('innodb_snapshot_isolation absent : MariaDB < 11.6, la 1020 ne se reproduit pas.');
        }
        $connection->executeStatement('SET SESSION innodb_snapshot_isolation = ON');
        $this->countAttemptsOnly();
        $this->concurrent = DriverManager::getConnection($connection->getParams());
        $boardId = $this->board->getId();
        // Comme board-service (UPDATE board SET card_seq …), validé après l'ouverture de l'instantané
        // (lecture du reçu) et avant l'INSERT notification qui vérifie la clé étrangère vers board.
        $listener = $this->onFirstPreFlush(function (Connection $c) use ($boardId): void {
            $c->executeStatement('UPDATE board SET card_seq = card_seq + 1 WHERE id = ?', [$boardId]);
        });
        try {
            [$status, $json] = $this->post($this->body());
        } finally {
            $this->em->getEventManager()->removeEventListener([Events::preFlush], $listener);
        }
        self::assertTrue($listener->fired, 'la mise à jour concurrente du tableau a eu lieu pendant la transaction');
        self::assertSame(1, (int) $this->concurrent->fetchOne('SELECT card_seq FROM board WHERE id = ?', [$boardId]), 'mise à jour concurrente validée');
        self::assertGreaterThan(2, $this->attempts(), 'le premier INSERT notification a échoué (conflit réel), puis la transaction a été rejouée');
        self::assertSame([200, ['created' => 2]], [$status, $json], 'conflit réel rejoué dans la même requête');
        self::assertSame(2, $this->notificationCount());
        self::assertSame($this->expectedRecipients(), $this->notifiedRecipients());
        self::assertSame(1, $this->receiptCount());
        self::assertSame($this->expectedRecipients(), $this->pushedUsers(), 'un seul push par destinataire');
    }

    /**
     * Écouteur preFlush à usage unique exécutant $action sur la connexion concurrente (autocommit).
     *
     * @param \Closure(Connection): void $action
     */
    private function onFirstPreFlush(\Closure $action): object
    {
        $listener = new class($this->concurrent, $action) {
            public bool $fired = false;

            public function __construct(private Connection $connection, private \Closure $action)
            {
            }

            public function preFlush(PreFlushEventArgs $args): void
            {
                if ($this->fired) {
                    return;
                }
                $this->fired = true;
                ($this->action)($this->connection);
            }
        };
        $this->em->getEventManager()->addEventListener([Events::preFlush], $listener);

        return $listener;
    }
}

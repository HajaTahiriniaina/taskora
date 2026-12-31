package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-023 — coût de la recherche des usages sur un volume réaliste : 12 000 cartes, 30 000
 * commentaires, 100 000 activités, 12 000 pièces jointes. La purge d'une carte et celle d'un
 * tableau de 12 000 fichiers restent loin du délai de la gateway (300 s) et de l'attente de verrou
 * d'InnoDB (50 s).
 */
@Tag("volume")
class PurgeFilesVolumeIT extends T5ApiTestBase {
  private static final int KEPT_CARDS = 9_000;
  private static final int PURGED_CARDS = 3_000;
  private static final int KEPT_LIST = 52203;
  private static final int PURGED_LIST = 52204;
  private static final int EXPIRED_CARDS = 20;
  private static final Duration CARD_LIMIT = Duration.ofSeconds(5);
  private static final Duration BOARD_LIMIT = Duration.ofSeconds(40);

  /** Clé conforme au motif, propre à {@code (sel, expression)}. */
  private static String key(String salt, String expression) {
    return "CONCAT('2026/12/', MD5(CONCAT('" + salt + "', " + expression + ")), '.png')";
  }

  private static String cards(int first, int count, int list, int board, String deletedAt) {
    return "INSERT INTO taskora.card (id, title, description, position, completed, priority,"
        + " created_at, list_id, number, board_id, deleted_at) SELECT "
        + first
        + " + seq, 'volume', CONCAT('<p>', REPEAT('texte de la carte ', 20), IF(seq % 3 = 0,"
        + " CONCAT('<img src=\"/uploads/', "
        + key("description-" + first, "seq")
        + ", '\">'), ''), '</p>'), seq, 0, 'none', '2026-11-02 10:00:00', "
        + list
        + ", 100 + seq, "
        + board
        + ", "
        + deletedAt
        + " FROM seq_1_to_"
        + count;
  }

  private static String attachments(int firstId, int firstCard, int count, int cardCount) {
    return "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
        + " card_id, thumb_key) SELECT "
        + firstId
        + " + seq, 'v.png', "
        + key("original-" + firstId, "seq")
        + ", 'image/png', 10, '2026-11-02 10:00:00', "
        + firstCard
        + " + 1 + seq % "
        + cardCount
        + ", "
        + key("miniature-" + firstId, "seq")
        + " FROM seq_1_to_"
        + count;
  }

  private static String comments(int firstCard, int count, int cardCount) {
    return "INSERT INTO taskora.comment (content, created_at, card_id, author_id)"
        + " SELECT CONCAT('<p>', REPEAT('un avis sur la carte ', 20), IF(seq % 3 = 0,"
        + " CONCAT('<a href=\"/uploads/', "
        + key("commentaire-" + firstCard, "seq")
        + ", '\">f</a>'), ''), '</p>'), '2026-11-02 10:00:00', "
        + firstCard
        + " + 1 + seq % "
        + cardCount
        + ", 1 FROM seq_1_to_"
        + count;
  }

  private static void seed() {
    BoardDatabase.rootExecute(
        List.of(
            cards(100_000, KEPT_CARDS, KEPT_LIST, T5Fixture.BOARD_B, "NULL"),
            cards(200_000, PURGED_CARDS, PURGED_LIST, T5Fixture.BOARD_TRASHED, "NULL"),
            cards(300_000, EXPIRED_CARDS, 52201, T5Fixture.BOARD, "'2026-11-20 09:00:00'"),
            attachments(100_000, 100_000, 7_000, KEPT_CARDS),
            attachments(200_000, 200_000, 5_000, PURGED_CARDS),
            attachments(300_000, 300_000, EXPIRED_CARDS, EXPIRED_CARDS),
            comments(100_000, 27_000, KEPT_CARDS),
            comments(200_000, 3_000, PURGED_CARDS),
            "INSERT INTO taskora.activity (type, data, created_at, card_id, actor_id)"
                + " SELECT 'moved', '{\"from\":\"À faire\",\"to\":\"Terminé\",\"board\":\"Volume\"}',"
                + " '2026-11-02 10:00:00', 100001 + seq % "
                + KEPT_CARDS
                + ", 1 FROM seq_1_to_100000",
            // la première image du tableau purgé sert encore sur une carte conservée
            "UPDATE taskora.card SET description = (SELECT CONCAT('/uploads/', storage_key) FROM"
                + " taskora.attachment WHERE id = 200001) WHERE id = 100001"));
  }

  private static Duration timed(Runnable work) {
    long start = System.nanoTime();
    work.run();
    return Duration.ofNanos(System.nanoTime() - start);
  }

  @Test
  @DisplayName(
      "SC-TRASH-023 — volume réaliste : purge de 20 cartes puis d'un tableau de 12 000 fichiers, clés exactes, durées bornées")
  void realisticVolume() {
    seed();
    Duration cards =
        timed(() -> {
          for (int i = 1; i <= EXPIRED_CARDS; i++) {
            assertStatus(t5.purgeCard(alice(), 300_000 + i), 204);
          }
        });
    int releasedByCards = storageKeys().size();
    Duration board =
        timed(() -> assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204));
    System.out.println(
        "SC-TRASH-023 carte="
            + cards.dividedBy(EXPIRED_CARDS).toMillis()
            + " ms, tableau="
            + board.toMillis()
            + " ms");

    // par carte : original et miniature ; une description sur trois cite une image
    assertThat(releasedByCards).isEqualTo(2 * EXPIRED_CARDS + EXPIRED_CARDS / 3);
    List<String> released = storageKeys().subList(releasedByCards, storageKeys().size());
    // 2 clés du jeu, 5 000 originaux et miniatures, 1 000 descriptions, 1 000 commentaires, moins
    // l'image encore citée
    assertThat(released).hasSize(2 + 10_000 + 1_000 + 1_000 - 1);
    assertThat(new HashSet<>(released)).hasSameSizeAs(released);
    assertThat(cards.dividedBy(EXPIRED_CARDS)).isLessThan(CARD_LIMIT);
    assertThat(board).isLessThan(BOARD_LIMIT);
  }
}

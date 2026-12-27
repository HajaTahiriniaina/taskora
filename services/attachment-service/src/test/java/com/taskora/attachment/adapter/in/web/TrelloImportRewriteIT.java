package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.RowProbe;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/** SC-IMPORT-013 et SC-IMPORT-061 (critique) — réécriture des liens sans perte. */
@Import(RowProbe.class)
class TrelloImportRewriteIT extends TrelloImportTestBase {
  private static final String CARDS_PREFIX = "/1/cards/" + "a".repeat(24) + "/attachments/";

  @BeforeEach
  void resetRows() {
    RowProbe.reset();
  }

  private static void text(String sql, Object... args) {
    try (Connection c = AttachmentDatabase.rootConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      ps.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void describe(int card, String description) {
    text("UPDATE taskora.card SET description = ? WHERE id = ?", description, card);
  }

  private static void comment(int card, String content) {
    text(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id) VALUES (?,"
            + " '2026-12-01 10:00:00', ?, ?)",
        content,
        card,
        T2Data.ALICE);
  }

  private static String description(int card) {
    return (String)
        AttachmentDatabase.query("SELECT description FROM taskora.card WHERE id = ?", card)
            .getFirst()
            .get("description");
  }

  private static List<String> comments(int card) {
    return AttachmentDatabase.query(
            "SELECT content FROM taskora.comment WHERE card_id = ? ORDER BY id", card)
        .stream()
        .map(r -> (String) r.get("content"))
        .toList();
  }

  /** Texte avec toutes les formes du motif et ce qui doit rester ; {@code %s} : la cible. */
  private static String mixed(String id, String target) {
    String other = "f".repeat(24);
    String base = "trello.com" + CARDS_PREFIX + id;
    boolean rewritten = target != null;
    List<String> replaced =
        List.of(
            "https://" + base + "/download/c.png",
            "http://" + base + "/previews/x/c.png?a=1&b=2",
            "https://api." + base + "/download/a%20b.png",
            "https://" + base + "/previews/");
    List<String> out = new ArrayList<>();
    String[] after = {")", "]", "\"", "'"};
    for (int i = 0; i < replaced.size(); i++) {
      out.add((rewritten ? target : replaced.get(i)) + after[i]);
    }
    for (String end : List.of("<br>", ">", " suite", "\nsuite", "\tsuite")) {
      out.add((rewritten ? target : replaced.getFirst()) + end);
    }
    // Hors motif : inchangés.
    out.add(id);
    out.add("https://" + base);
    out.add("https://" + base + "/autre/c.png");
    out.add("ftp://" + base + "/download/c.png");
    out.add("https://www." + base + "/download/c.png");
    out.add("https://trello.com" + CARDS_PREFIX + other + "/download/c.png");
    out.add("https://exemple.test" + CARDS_PREFIX + id + "/download/c.png");
    return "Début é " + String.join(" | ", out) + " fin.";
  }

  @Test
  @DisplayName(
      "SC-IMPORT-013 liens download et previews réécrits en description et commentaire, ce tableau seul")
  void linksRewritten() {
    Copy copy = Copy.of(CARD);
    String id = TrelloImport.trelloId(copy.fileId);
    describe(CARD, mixed(id, null));
    describe(T2Data.CARD_ARCHIVED, mixed(id, null));
    comment(T2Data.CARD_TRASHED, mixed(id, null));
    describe(T2Data.CARD_EVE, mixed(id, null));
    comment(T2Data.CARD_EVE, mixed(id, null));

    Imported result = copy(copy);

    String expected = mixed(id, "/uploads/" + result.key());
    assertThat(description(CARD)).isEqualTo(expected);
    assertThat(description(T2Data.CARD_ARCHIVED)).isEqualTo(expected);
    assertThat(comments(T2Data.CARD_TRASHED)).containsExactly(expected);
    assertThat(description(T2Data.CARD_EVE)).isEqualTo(mixed(id, null));
    assertThat(comments(T2Data.CARD_EVE)).containsExactly(mixed(id, null));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-061 description modifiée pendant la copie : la modification est conservée")
  void concurrentEditKept() throws Exception {
    Copy copy = Copy.of(CARD);
    String link =
        "https://trello.com" + CARDS_PREFIX + TrelloImport.trelloId(copy.fileId) + "/download/c";
    describe(CARD, "avant " + link);
    CompletableFuture<Wire.Answer> send;
    try (Connection user = AttachmentDatabase.rootConnection()) {
      user.setAutoCommit(false);
      try (PreparedStatement ps =
          user.prepareStatement("UPDATE taskora.card SET description = ? WHERE id = ?")) {
        ps.setString(1, "modifié par l'utilisateur " + link);
        ps.setInt(2, CARD);
        ps.executeUpdate();
      }
      send = CompletableFuture.supplyAsync(() -> copy.send(port));
      awaitLockWait(send);
      user.commit();
    }

    Imported result = imported(send.get(60, TimeUnit.SECONDS), 201);

    assertThat(description(CARD)).isEqualTo("modifié par l'utilisateur /uploads/" + result.key());
  }

  /**
   * Attend que la copie bute sur le verrou de la carte. Le cache d'INNODB_TRX n'est rafraîchi que
   * s'il n'a pas été lu depuis 100 ms : l'intervalle doit rester nettement au-dessus.
   */
  private static void awaitLockWait(CompletableFuture<?> send) {
    long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    while (AttachmentDatabase.count(
            "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")
        == 0) {
      assertThat(send).as("la copie doit attendre le verrou de la carte").isNotDone();
      assertThat(System.nanoTime()).isLessThan(limit);
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(250));
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-061 2 000 cartes citent le fichier : toutes réécrites, un texte à la fois")
  void twoThousandCardsOneTextAtATime() {
    Copy copy = Copy.of(CARD);
    String link =
        "https://trello.com" + CARDS_PREFIX + TrelloImport.trelloId(copy.fileId) + "/download/c";
    StringBuilder insert =
        new StringBuilder(
            "INSERT INTO taskora.card (id, title, description, position, completed, priority,"
                + " created_at, list_id, number, board_id) VALUES ");
    int list = listOfCard();
    for (int i = 0; i < 2000; i++) {
      insert
          .append(i == 0 ? "" : ",")
          .append(
              "(%d,'c','n%d %s',1,0,'none','2026-12-01 10:00:00',%d,%d,9501)"
                  .formatted(20_000 + i, i, link, list, 20_000 + i));
    }
    AttachmentDatabase.rootExecute(List.of(insert.toString()));

    Imported result = copy(copy);

    assertThat(
            AttachmentDatabase.count(
                "SELECT COUNT(*) FROM taskora.card WHERE id >= 20000 AND description ="
                    + " CONCAT('n', id - 20000, ?)",
                " /uploads/" + result.key()))
        .isEqualTo(2000);
    assertThat(RowProbe.textRows()).allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(1));
    assertThat(RowProbe.textRows().stream().mapToInt(Integer::intValue).sum())
        .as("lignes de texte réellement lues")
        .isGreaterThanOrEqualTo(2000);
  }

  private static int listOfCard() {
    return (int)
        AttachmentDatabase.count("SELECT list_id FROM taskora.card WHERE id = ?", T2Data.CARD);
  }
}

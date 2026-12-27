package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.AbandonApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.DescriptionProbe;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.Import;

/**
 * SC-IMPORT-064 et 065 (critiques), volet board : texte de {@code TrelloFileTransfer::abandon},
 * idempotence par contenu, une seule transaction.
 */
@Import(DescriptionProbe.class)
class TrelloAbandonIT extends AbandonApiTestBase {
  private static final String TRIGGER = "test_abandon_panne";

  @AfterEach
  void removeTrigger() {
    BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora." + TRIGGER));
  }

  static Stream<Arguments> descriptions() {
    return Stream.of(
        Arguments.of("aucune", null, ""),
        Arguments.of("vide", "", ""),
        Arguments.of("espaces seuls", " \t\r\n ", ""),
        Arguments.of("texte", "Avant", "Avant" + SEPARATOR),
        // trim() de PHP : espace, tabulation, CR, LF, NUL et tabulation verticale, rien d'autre.
        Arguments.of(
            "trim de PHP",
            "\n\t \u000B\u00a0Avant\f\u00a0 \r\n\u000B\u0000",
            "\u00a0Avant\f\u00a0" + SEPARATOR),
        // Spec §3.6 point 3 : « 0 » n'est pas vide (PHP le tient pour faux et colle le titre).
        Arguments.of("zéro", "0", "0" + SEPARATOR));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("descriptions")
  @DisplayName("SC-IMPORT-064 texte exact de Symfony, description épurée, lignes dans l'ordre reçu")
  void exactText(String label, String before, String prefix) {
    if (before != null) {
      describe(CARD_A, before);
    }

    assertStatus(abandon(List.of(item(CARD_A, 2), item(CARD_A, 1))), 204);

    assertThat(description(CARD_A)).isEqualTo(prefix + TITLE + "\n" + line(2) + "\n" + line(1));
  }

  @Test
  @DisplayName("SC-IMPORT-064 nom et URL écrits tels quels, fichiers répartis par carte")
  void rawValuesPerCard() {
    String name = "a](b) *é* <x> 😀.png";

    assertStatus(
        abandon(List.of(item(CARD_A, name, url(1)), item(CARD_B, 2), item(CARD_A, 3))), 204);

    assertThat(description(CARD_A))
        .isEqualTo(TITLE + "\n- [" + name + "](" + url(1) + ")\n" + line(3));
    assertThat(description(CARD_B)).isEqualTo(TITLE + "\n" + line(2));
    assertThat(description(CARD_C)).isNull();
  }

  @Test
  @DisplayName("SC-IMPORT-064 rejeu : rien n'est répété, description inchangée")
  void replayChangesNothing() {
    describe(CARD_A, "Avant");
    List<Object> files = List.of(item(CARD_A, 1), item(CARD_A, 2));
    assertStatus(abandon(files), 204);
    String once = description(CARD_A);

    assertStatus(abandon(files), 204);

    assertThat(once).isEqualTo("Avant" + SEPARATOR + TITLE + "\n" + line(1) + "\n" + line(2));
    assertThat(description(CARD_A)).isEqualTo(once);
  }

  @Test
  @DisplayName("SC-IMPORT-064 la section finale est complétée, sans second titre")
  void sectionCompleted() {
    describe(CARD_A, "Avant");
    assertStatus(abandon(List.of(item(CARD_A, 1))), 204);

    assertStatus(abandon(List.of(item(CARD_A, 1), item(CARD_A, 2))), 204);

    assertThat(description(CARD_A))
        .isEqualTo("Avant" + SEPARATOR + TITLE + "\n" + line(1) + "\n" + line(2));
  }

  @Test
  @DisplayName("SC-IMPORT-064 section écrite par Symfony puis complétée : un seul titre")
  void symfonySectionCompleted() {
    describe(CARD_A, TITLE + "\n" + line(1) + "\n");

    assertStatus(abandon(List.of(item(CARD_A, 2))), 204);

    assertThat(description(CARD_A)).isEqualTo(TITLE + "\n" + line(1) + "\n" + line(2));
  }

  @Test
  @DisplayName("SC-IMPORT-064 texte ajouté après la section : une nouvelle section à la fin")
  void sectionNotAtTheEnd() {
    String before = TITLE + "\n" + line(1) + "\n\nnote de l'utilisateur";
    describe(CARD_A, before);

    assertStatus(abandon(List.of(item(CARD_A, 1), item(CARD_A, 2))), 204);

    assertThat(description(CARD_A)).isEqualTo(before + SEPARATOR + TITLE + "\n" + line(2));
  }

  @Test
  @DisplayName("SC-IMPORT-064 rien à ajouter : description laissée octet pour octet")
  void nothingToAdd() {
    String before = "  déjà là :\n" + line(1) + "\nsuite  \n";
    describe(CARD_A, before);

    assertStatus(abandon(List.of(item(CARD_A, 1))), 204);

    assertThat(description(CARD_A)).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-064 deux fois la même ligne dans la requête : écrite une fois")
  void duplicateInOneRequest() {
    assertStatus(abandon(List.of(item(CARD_A, 1), item(CARD_A, 1))), 204);

    assertThat(description(CARD_A)).isEqualTo(TITLE + "\n" + line(1));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-065 carte disparue ignorée ; ni historique, ni notification, ni événement, rien"
          + " d'autre que les descriptions")
  void goneCardIgnoredAndNoSideEffect() {
    Map<String, Object> before = allButDescriptions();

    assertStatus(abandon(List.of(item(GONE_CARD, 1), item(CARD_A, 2))), 204);

    assertThat(description(CARD_A)).isEqualTo(TITLE + "\n" + line(2));
    assertThat(allButDescriptions()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-065 toutes les cartes disparues : 204, rien d'écrit")
  void onlyGoneCards() {
    Map<String, Object> before = everything();

    assertStatus(abandon(List.of(item(GONE_CARD, 1))), 204);

    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-065 carte d'un autre tableau : 400, rien d'écrit, pas même les autres")
  void foreignCard() {
    Map<String, Object> before = everything();

    RawExchange r = rawAbandon(body(List.of(item(CARD_A, 1), item(FOREIGN_CARD, 2))));

    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(json(r.body()))
        .isEqualTo(json("{\"error\":\"Le champ \\\"files[1].cardId\\\" est invalide.\"}"));
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-065 panne à la seconde carte : 500, une seule transaction, rien d'écrit")
  void oneTransaction() {
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora."
                + TRIGGER
                + " BEFORE UPDATE ON taskora.card FOR EACH ROW IF NEW.id = "
                + CARD_B
                + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne de test'; END IF"));
    Map<String, Object> before = everything();

    RawExchange r = rawAbandon(body(List.of(item(CARD_A, 1), item(CARD_B, 2))));

    assertThat(r.status()).as(r.body()).isEqualTo(500);
    assertThat(json(r.body())).isEqualTo(json("{\"error\":\"Erreur interne du serveur.\"}"));
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 description modifiée pendant l'abandon : la modification est conservée")
  void concurrentEditKept() throws Exception {
    describe(CARD_A, "avant");
    CompletableFuture<RawExchange> call;
    try (Connection user = BoardDatabase.rootConnection()) {
      user.setAutoCommit(false);
      try (PreparedStatement ps =
          user.prepareStatement("UPDATE taskora.card SET description = ? WHERE id = ?")) {
        ps.setString(1, "modifié par l'utilisateur");
        ps.setInt(2, CARD_A);
        ps.executeUpdate();
      }
      call = CompletableFuture.supplyAsync(() -> rawAbandon(body(List.of(item(CARD_A, 1)))));
      // Cache d'INNODB_TRX : rafraîchi seulement après 100 ms sans lecture.
      long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
      while (count(
              "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")
          == 0) {
        assertThat(call).as("l'abandon doit attendre le verrou de la carte").isNotDone();
        assertThat(System.nanoTime()).isLessThan(limit);
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(250));
      }
      user.commit();
    }

    assertThat(call.get(60, TimeUnit.SECONDS).status()).isEqualTo(204);
    assertThat(description(CARD_A))
        .isEqualTo("modifié par l'utilisateur" + SEPARATOR + TITLE + "\n" + line(1));
  }

  @Test
  @DisplayName("SC-IMPORT-064 une description à la fois en mémoire")
  void oneDescriptionAtATime() {
    describe(CARD_A, "a");
    describe(CARD_B, "b");
    describe(CARD_C, "c");
    DescriptionProbe.reset();

    assertStatus(abandon(List.of(item(CARD_A, 1), item(CARD_B, 2), item(CARD_C, 3))), 204);

    List<Integer> rows = DescriptionProbe.rows();
    assertThat(rows).allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(1));
    assertThat(rows.stream().mapToInt(Integer::intValue).sum())
        .as("descriptions réellement lues")
        .isGreaterThanOrEqualTo(3);
  }
}

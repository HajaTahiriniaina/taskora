package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.Import;

/**
 * SC-TRASH-020 à 022 — purge à la demande d'une carte, d'une liste, d'un tableau : un fichier qui
 * sert encore ailleurs (tout tableau, archives et corbeille comprises) n'est jamais libéré ; un
 * fichier cité seulement par un texte emporté l'est ; les traces emportées par la cascade ne
 * bloquent rien ; le dernier usage libère.
 */
@Import(SqlCounter.class)
class PurgeSharedFilesIT extends T5ApiTestBase {
  private static final String CITED = "2026/12/52b00000000000000000000000000001.png";
  private static final String CITED_2 = "2026/12/52b00000000000000000000000000002/devis.pdf";
  private static final String CITED_3 = "2026/12/52b00000000000000000000000000003.webp";

  private static String img(String key) {
    return "<p>t5-secret <img src=\"/uploads/" + key + "\"></p>";
  }

  private static String link(String key) {
    return "<p>t5-secret <a href=\"https://taskora.exemple.test/uploads/" + key + "\">f</a></p>";
  }

  private static void describe(int card, String html) {
    BoardDatabase.rootExecute("UPDATE taskora.card SET description = ? WHERE id = ?", html, card);
  }

  private static void comment(int card, String html) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id)"
            + " VALUES (?, '2026-11-03 10:00:00', ?, 3)",
        html,
        card);
  }

  private static List<String> without(List<String> keys, String... kept) {
    List<String> out = new ArrayList<>(keys);
    out.removeAll(List.of(kept));
    return out;
  }

  private void purgeCard() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
  }

  // ------------------------------------------------------------------ SC-TRASH-020

  private static Arguments use(String label, String sql, Object... args) {
    return Arguments.of(label, sql, args);
  }

  static Stream<Arguments> usesElsewhere() {
    String cite = "voir /uploads/" + T5Fixture.KEY_PHOTO;
    String json = "{\"item\":\"\\/uploads\\/" + T5Fixture.KEY_PHOTO.replace("/", "\\/") + "\"}";
    String description = "UPDATE taskora.card SET description = ? WHERE id = ?";
    String comment =
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id)"
            + " VALUES (?, '2026-11-03 10:00:00', ?, 3)";
    return Stream.of(
        use("description, même tableau", description, img(T5Fixture.KEY_PHOTO), 52302),
        use("description, carte dans la corbeille", description, img(T5Fixture.KEY_PHOTO), 52303),
        use("description, autre tableau", description, link(T5Fixture.KEY_PHOTO), 52304),
        use("description, carte archivée", description, cite, 52306),
        use("description, tableau dans la corbeille", description, cite, 52308),
        use("commentaire, autre tableau", comment, img(T5Fixture.KEY_PHOTO), 52304),
        use(
            "miniature d'une autre pièce jointe",
            "UPDATE taskora.attachment SET thumb_key = ? WHERE id = 52504",
            T5Fixture.KEY_PHOTO),
        use(
            "description d'un tableau",
            "UPDATE taskora.board SET description = ? WHERE id = 52102",
            cite),
        use(
            "champ personnalisé du même tableau",
            "UPDATE taskora.custom_field SET options = ? WHERE id = 52801",
            json),
        use(
            "historique d'une carte conservée",
            "UPDATE taskora.activity SET data = ? WHERE id = 52952",
            json));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("usesElsewhere")
  @DisplayName("SC-TRASH-020 — carte purgée, fichier encore utilisé ailleurs : gardé")
  void usedElsewhereKept(String label, String sql, Object[] args) {
    BoardDatabase.rootExecute(sql, args);
    purgeCard();
    assertThat(storageKeys())
        .as(label)
        .containsExactlyElementsOf(without(T5Fixture.KEYS_OF_TRASHED_CARD, T5Fixture.KEY_PHOTO));
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — liste purgée : le fichier cité par une carte d'une autre liste reste")
  void listKeepsSharedFile() {
    describe(T5Fixture.CARD_LIVE, img(T5Fixture.KEY_LIST_ARCHIVED));
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys()).containsExactly(T5Fixture.KEY_LIST_LIVE, T5Fixture.KEY_LIST_TRASHED);
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — tableau purgé : le fichier cité par un autre tableau, même dans la corbeille, reste")
  void boardKeepsSharedFile() {
    List<String> keys = keysOfBoard(T5Fixture.BOARD_TRASHED);
    assertThat(keys).hasSize(2);
    comment(T5Fixture.CARD_IN_TRASHED_BOARD_2, link(keys.getFirst()));
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    assertThat(storageKeys()).containsExactly(keys.get(1));
  }

  private static List<String> keysOfBoard(int board) {
    return query(
            "SELECT a.storage_key FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id"
                + " WHERE c.board_id = ? ORDER BY a.id",
            board)
        .stream()
        .map(r -> String.valueOf(r.get("storage_key")))
        .toList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — fichier d'autrui cité par la carte purgée (texte et commentaire) : jamais libéré, aucun message")
  void foreignFileNeverReleased() {
    describe(T5Fixture.CARD_TRASHED_NO_FILES, img(T5Fixture.KEY_BOARD_B));
    comment(T5Fixture.CARD_TRASHED_NO_FILES, link(T5Fixture.KEY_LIVE));
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED_NO_FILES), 204);
    assertThat(storageMessages()).isEmpty();
    assertThat(heldEvents("CardPurged")).hasSize(1);
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE id IN (52504, 52508)"))
        .isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — historique et fichier Trello de la carte purgée citent le fichier : emportés par la cascade, ils ne bloquent rien")
  void cascadedTracesDoNotBlock() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.activity SET data = ? WHERE id = 52951",
        "{\"name\":\"" + T5Fixture.KEY_PHOTO + "\"}");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.trello_import_file (id, trello_id, url, name, bytes, date, cover,"
            + " status, board_id, card_id, uploader_id, attachment_id) VALUES (52990,"
            + " '5f0000000000000000000001', ?, 'plan.pdf', 1, '2026-11-02 10:00:00', 0, 'done',"
            + " 52101, 52301, 1, 52502)",
        "https://taskora.exemple.test/uploads/" + T5Fixture.KEY_PLAN);
    purgeCard();
    assertThat(exists("activity", 52951)).isFalse();
    assertThat(exists("trello_import_file", 52990)).isFalse();
    assertThat(storageKeys()).containsExactlyElementsOf(T5Fixture.KEYS_OF_TRASHED_CARD);
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — une seule recherche d'usages par purge ; aucune quand la carte n'a aucun fichier")
  void lookups() {
    SqlCounter.reset();
    purgeCard();
    assertThat(lookupCount()).isOne();
    SqlCounter.reset();
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED_NO_FILES), 204);
    assertThat(lookupCount()).isZero();
  }

  private static long lookupCount() {
    return SqlCounter.statements().stream().filter(s -> s.contains("checklist_item")).count();
  }

  // ------------------------------------------------------------------ SC-TRASH-021

  @Test
  @DisplayName(
      "SC-TRASH-021 — carte : fichiers cités par la description et par un commentaire dont la pièce jointe a été supprimée, publiés après les pièces jointes ; aucun appel au stockage")
  void citedFilesOfCard() {
    describe(T5Fixture.CARD_TRASHED, img(CITED));
    comment(T5Fixture.CARD_TRASHED, link(CITED_2) + img(T5Fixture.KEY_PHOTO));
    purgeCard();
    List<String> expected = new ArrayList<>(T5Fixture.KEYS_OF_TRASHED_CARD);
    expected.addAll(List.of(CITED, CITED_2));
    assertThat(storageKeys()).containsExactlyElementsOf(expected);
    assertThat(storageMessages()).hasSize(1);
    assertThat(SymfonyStub.server().getAllServeEvents()).as("aucun appel").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-021 — liste : textes de toutes ses cartes (vivante, archivée, dans la corbeille)")
  void citedFilesOfList() {
    describe(T5Fixture.CARD_LIVE_IN_TRASHED_LIST, img(CITED));
    describe(T5Fixture.CARD_ARCHIVED_IN_TRASHED_LIST, link(CITED_2));
    comment(T5Fixture.CARD_TRASHED_IN_TRASHED_LIST, img(CITED_3));
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys())
        .containsExactly(
            T5Fixture.KEY_LIST_LIVE,
            T5Fixture.KEY_LIST_ARCHIVED,
            T5Fixture.KEY_LIST_TRASHED,
            CITED,
            CITED_2,
            CITED_3);
  }

  @Test
  @DisplayName(
      "SC-TRASH-021 — tableau : sa description, les descriptions et les commentaires de ses cartes")
  void citedFilesOfBoard() {
    List<String> expected = new ArrayList<>(keysOfBoard(T5Fixture.BOARD_TRASHED));
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET description = ? WHERE id = ?",
        img(CITED),
        T5Fixture.BOARD_TRASHED);
    describe(T5Fixture.CARD_LIVE_IN_TRASHED_BOARD, link(CITED_2));
    comment(T5Fixture.CARD_TRASHED_IN_TRASHED_BOARD, img(CITED_3));
    assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204);
    expected.addAll(List.of(CITED, CITED_2, CITED_3));
    assertThat(storageKeys()).containsExactlyElementsOf(expected);
  }

  @Test
  @DisplayName(
      "SC-TRASH-021 — purge d'une carte ou d'une liste : la description du tableau, conservé, n'est pas touchée")
  void boardDescriptionSurvives() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET description = ? WHERE id = ?", img(CITED), T5Fixture.BOARD);
    describe(T5Fixture.CARD_TRASHED, img(CITED));
    describe(T5Fixture.CARD_LIVE_IN_TRASHED_LIST, img(CITED));
    purgeCard();
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys()).isNotEmpty().doesNotContain(CITED);
  }

  // ------------------------------------------------------------------ SC-TRASH-022

  @Test
  @DisplayName(
      "SC-TRASH-022 — carte puis liste qui partagent un fichier : gardé à la première purge, libéré à la seconde")
  void lastUseReleases() {
    describe(T5Fixture.CARD_TRASHED_NO_FILES, img(CITED));
    comment(T5Fixture.CARD_LIVE_IN_TRASHED_LIST, link(CITED));
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED_NO_FILES), 204);
    assertThat(storageMessages()).isEmpty();
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys()).contains(CITED);
  }

  @Test
  @DisplayName("SC-TRASH-022 — deux cartes de la même liste partagent un fichier : publié une fois")
  void sharedInsideTheSamePurge() {
    describe(T5Fixture.CARD_LIVE_IN_TRASHED_LIST, img(CITED));
    describe(T5Fixture.CARD_ARCHIVED_IN_TRASHED_LIST, img(CITED));
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys()).containsOnlyOnce(CITED);
  }
}

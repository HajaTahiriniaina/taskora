package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.body;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.LotBThumbnailStub;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-018 (couverture image : IDOR, non-image, couleur effacée, activité) et SC-CARD-037
 * (miniature déléguée à Symfony : {@code POST /internal/attachments/{id}/thumbnail} demandé AVANT
 * la transaction, secret {@code INTERNAL_SECRET_BOARD_TO_ATTACHMENT}, repli sur l'original si
 * Symfony échoue, jamais d'appel pour une pièce jointe refusée). Preuve de « avant la transaction »
 * : pendant que l'appel à Symfony est en vol (délai WireMock), aucune transaction du compte {@code
 * board} n'est ouverte et aucun verrou n'est tenu sur {@code board}, {@code board_member}, {@code
 * board_list}, {@code card} ni {@code attachment} (B-ADR-4 point 5 : aucun appel réseau dans une
 * transaction).
 */
class CoverImageIT extends T2ApiTestBase {
  private static final String BAD_COVER =
      "Seule une image jointe à cette carte peut servir de couverture.";
  private static final int CARD = T2Fixture.CARD_DETAIL; // 3001 : couverture 5001 (avec miniature)
  private static final int NO_THUMB = T2Fixture.ATT_IMAGE_NO_THUMB; // 5002
  private static final String NO_THUMB_ORIGINAL = "/uploads/t2/schema-sans-miniature.jpg";
  private static final String NO_THUMB_GENERATED = "t2/thumb/schema-sans-miniature.webp";

  private Response cover(int cardId, String rawCoverAttachmentId) {
    return t2.updateCard(owner(), cardId, "{\"coverAttachmentId\":" + rawCoverAttachmentId + "}");
  }

  // ------------------------------------------------------------------ SC-CARD-037 : avant la
  // transaction

  /** Transactions InnoDB ouvertes par le compte board (connexions du service). */
  private static long boardTransactions() {
    return BoardDatabase.count(
        "SELECT COUNT(*) FROM information_schema.INNODB_TRX t JOIN information_schema.PROCESSLIST p"
            + " ON p.ID = t.trx_mysql_thread_id WHERE p.USER = 'board'");
  }

  /**
   * Prend (puis relâche) les verrous d'écriture du chemin de modification ; échoue si board en
   * tient un.
   */
  private static void assertNoRowLockHeld(int cardId, int attachmentId) {
    assertThatCode(
            () -> {
              try (Connection c = BoardDatabase.rootConnection();
                  Statement s = c.createStatement()) {
                s.execute("SET SESSION innodb_lock_wait_timeout = 1");
                c.setAutoCommit(false);
                try {
                  for (String sql :
                      List.of(
                          "SELECT id FROM taskora.board WHERE id = 2101 FOR UPDATE",
                          "SELECT id FROM taskora.board_member WHERE board_id = 2101 FOR UPDATE",
                          "SELECT id FROM taskora.board_list WHERE board_id = 2101 FOR UPDATE",
                          "SELECT id FROM taskora.card WHERE id = " + cardId + " FOR UPDATE",
                          "SELECT id FROM taskora.attachment WHERE id = "
                              + attachmentId
                              + " FOR UPDATE",
                          "SELECT id FROM taskora.activity WHERE card_id = "
                              + cardId
                              + " FOR UPDATE")) {
                    s.execute(sql);
                  }
                } finally {
                  c.rollback();
                  s.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                }
              }
            })
        .as("aucun verrou tenu par board-service pendant l'appel à Symfony")
        .doesNotThrowAnyException();
  }

  /**
   * Choisit {@code attachmentId} comme couverture pendant que Symfony « génère la miniature » : la
   * requête reste suspendue sur WireMock (délai), le test contrôle l'état de la base, écrit {@code
   * thumb_key} comme le ferait Symfony, puis laisse répondre.
   */
  private Response coverWhileSymfonyGeneratesTheThumbnail(
      int cardId, int attachmentId, String thumbKey) throws Exception {
    LotBThumbnailStub.answerKey(attachmentId, thumbKey, 3_000);
    CompletableFuture<Response> pending =
        CompletableFuture.supplyAsync(
            () -> t2.updateCard(owner(), cardId, body("coverAttachmentId", attachmentId)));
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> LotBThumbnailStub.calls(attachmentId).size() == 1);
    assertThat(pending.isDone()).as("la requête attend la réponse de Symfony").isFalse();
    assertThat(boardTransactions())
        .as("aucune transaction ouverte pendant l'appel réseau (avant la transaction)")
        .isZero();
    assertNoRowLockHeld(cardId, attachmentId);
    assertThat(
            BoardDatabase.scalar(
                "SELECT cover_attachment_id FROM taskora.card WHERE id = ?", cardId))
        .as("rien n'est encore écrit")
        .isNotEqualTo(String.valueOf(attachmentId));
    BoardDatabase.rootExecute(
        "UPDATE taskora.attachment SET thumb_key = ? WHERE id = ?", thumbKey, attachmentId);
    return pending.get(20, TimeUnit.SECONDS);
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — image sans miniature choisie comme couverture : Symfony est appelé AVANT la transaction (aucune transaction ni verrou pendant l'appel), coverImage = miniature, couleur effacée, cover_set {image}")
  void thumbnailIsRequestedBeforeTheTransaction() throws Exception {
    long before = LotBCards.lastActivityId();
    Response r = coverWhileSymfonyGeneratesTheThumbnail(CARD, NO_THUMB, NO_THUMB_GENERATED);
    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("coverAttachmentId").asInt()).isEqualTo(NO_THUMB);
    assertThat(card.get("coverImage").asString()).isEqualTo("/uploads/" + NO_THUMB_GENERATED);
    assertThat(card.get("cover").isNull()).isTrue();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "cover_set", "{\"image\":\"schema.jpg\"}", 1);
    assertThat(LotBThumbnailStub.calls()).as("un seul appel").hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — image postée dans un commentaire (sans miniature) : même parcours, miniature demandée avant la transaction, coverImage vers la miniature")
  void imagePostedInACommentGetsItsThumbnail() throws Exception {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key) VALUES (5101, 'capture-4000px.png',"
            + " 't2/capture-4000px.png', 'image/png', 4096000, '2026-11-26 09:00:00', 3001, 3, 6001, NULL, NULL)");
    long before = LotBCards.lastActivityId();
    Response r = coverWhileSymfonyGeneratesTheThumbnail(CARD, 5101, "t2/thumb/capture-4000px.webp");
    assertStatus(r, 200);
    assertThat(json(r).get("coverImage").asString())
        .isEqualTo("/uploads/t2/thumb/capture-4000px.webp");
    assertThat(json(r).get("coverAttachmentId").asInt()).isEqualTo(5101);
    assertThat(
            LotBCards.activitiesSince(before, CARD).stream()
                .map(a -> a.get("type") + " " + a.get("data"))
                .toList())
        .containsExactly("cover_set {\"image\":\"capture-4000px.png\"}");
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — l'appel à Symfony est un POST /internal/attachments/{id}/thumbnail avec X-Internal-Secret = INTERNAL_SECRET_BOARD_TO_ATTACHMENT (jamais un jeton utilisateur)")
  void callCarriesTheBoardToAttachmentSecret() {
    LotBThumbnailStub.answerKey(NO_THUMB, NO_THUMB_GENERATED, 0);
    assertStatus(cover(CARD, "5002"), 200);
    List<LoggedRequest> calls = LotBThumbnailStub.calls();
    assertThat(calls).hasSize(1);
    LoggedRequest call = calls.getFirst();
    assertThat(call.getMethod().getName()).isEqualTo("POST");
    assertThat(call.getUrl()).isEqualTo("/internal/attachments/5002/thumbnail");
    assertThat(call.getHeader("X-Internal-Secret")).isEqualTo(BOARD_TO_ATTACHMENT_SECRET);
    assertThat(call.getHeader("X-Internal-Secret")).isNotEqualTo(IDENTITY_TO_BOARD_SECRET);
    assertThat(call.getHeader("Authorization"))
        .as("le jeton de l'utilisateur n'est jamais transmis à Symfony")
        .isNull();
    assertThat(call.getBodyAsString()).doesNotContain("@exemple.test");
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — miniature déjà connue de Symfony : appel quand même (idempotent), coverImage = miniature de la base, activité cover_set {image}")
  void existingThumbnailIsStillRequestedAndUsed() {
    LotBThumbnailStub.answerKey(5005, "t2/thumb/autre-carte.png", 0);
    long before = LotBCards.lastActivityId();
    Response r = cover(T2Fixture.CARD_B, "5005");
    assertStatus(r, 200);
    assertThat(json(r).get("coverImage").asString()).isEqualTo("/uploads/t2/thumb/autre-carte.png");
    assertThat(LotBThumbnailStub.calls(5005)).hasSize(1);
    assertThat(LotBCards.typesSince(before, T2Fixture.CARD_B)).containsExactly("cover_set");
  }

  // ------------------------------------------------------------------ SC-CARD-037 : repli sur
  // l'original

  @ParameterizedTest(name = "Symfony répond {0}")
  @ValueSource(ints = {500, 502, 503, 401, 404, 400})
  @DisplayName(
      "SC-CARD-037 — Symfony en échec (5xx, 401, 404, 400) : l'original sert de couverture, 200, activité cover_set {image}, base cohérente")
  void symfonyErrorFallsBackToTheOriginal(int status) {
    LotBThumbnailStub.answerStatus(NO_THUMB, status, 0);
    long before = LotBCards.lastActivityId();
    Response r = cover(CARD, "5002");
    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("coverImage").asString()).isEqualTo(NO_THUMB_ORIGINAL);
    assertThat(card.get("coverAttachmentId").asInt()).isEqualTo(NO_THUMB);
    assertThat(card.get("cover").isNull()).isTrue();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "cover_set", "{\"image\":\"schema.jpg\"}", 1);
    assertThat(LotBThumbnailStub.calls(NO_THUMB)).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — thumbKey null (non image côté Symfony ou échec de génération) : l'original sert de couverture, 200")
  void nullThumbKeyFallsBackToTheOriginal() {
    LotBThumbnailStub.answerNull(NO_THUMB);
    Response r = cover(CARD, "5002");
    assertStatus(r, 200);
    assertThat(json(r).get("coverImage").asString()).isEqualTo(NO_THUMB_ORIGINAL);
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — réponse de Symfony illisible (HTML, JSON tronqué, objet vide) : l'original sert de couverture, 200, jamais 5xx")
  void garbageAnswerFallsBackToTheOriginal() {
    for (String garbage : List.of("<html>erreur</html>", "{\"thumbKey\":", "{}", "[]", "\"x\"")) {
      LotBThumbnailStub.answerRaw(NO_THUMB, 200, "application/json", garbage);
      Response r = cover(CARD, "5002");
      assertStatus(r, 200);
      assertThat(json(r).get("coverImage").asString()).as(garbage).isEqualTo(NO_THUMB_ORIGINAL);
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "CONNECTION_RESET_BY_PEER",
        "EMPTY_RESPONSE",
        "MALFORMED_RESPONSE_CHUNK",
        "RANDOM_DATA_THEN_CLOSE"
      })
  @DisplayName(
      "SC-CARD-037 — Symfony injoignable (connexion coupée, réponse vide ou corrompue) : l'original sert de couverture, 200")
  void unreachableSymfonyFallsBackToTheOriginal(String fault) {
    LotBThumbnailStub.fault(NO_THUMB, Fault.valueOf(fault));
    long before = LotBCards.lastActivityId();
    Response r = cover(CARD, "5002");
    assertStatus(r, 200);
    assertThat(json(r).get("coverImage").asString()).isEqualTo(NO_THUMB_ORIGINAL);
    assertThat(LotBCards.typesSince(before, CARD)).containsExactly("cover_set");
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — aucun stub côté Symfony (404 par défaut de WireMock) : l'original sert de couverture, 200")
  void unknownEndpointFallsBackToTheOriginal() {
    Response r = cover(CARD, "5002");
    assertStatus(r, 200);
    assertThat(json(r).get("coverImage").asString()).isEqualTo(NO_THUMB_ORIGINAL);
  }

  @Test
  @DisplayName(
      "SC-CARD-037 — Symfony trop lent (7 s) : délai court de 5 s au plus, puis l'original sert de couverture, 200 ; aucune transaction n'a attendu")
  void slowSymfonyTimesOut() {
    LotBThumbnailStub.answerKey(NO_THUMB, NO_THUMB_GENERATED, 7_000);
    long started = System.nanoTime();
    Response r = cover(CARD, "5002");
    long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    assertStatus(r, 200);
    assertThat(elapsedMillis).as("délai court : au plus 5 s + marge").isLessThan(6_500);
    assertThat(json(r).get("coverImage").asString()).isEqualTo(NO_THUMB_ORIGINAL);
    assertThat(boardTransactions()).isZero();
  }

  // ------------------------------------------------------------------ SC-CARD-018 : refus sans
  // aucun appel

  @ParameterizedTest(name = "pièce jointe {0}")
  @ValueSource(ints = {5005, 5003, 5004, 5007, 5006})
  @DisplayName(
      "SC-CARD-018 — image d'une autre carte (autre carte du tableau, autre tableau), non image (PDF, fichier de commentaire) → 400 « Seule une image jointe à cette carte… », AUCUN appel à Symfony, rien d'écrit")
  void refusedAttachmentsNeverCallSymfony(int attachmentId) {
    LotBThumbnailStub.answerKey(attachmentId, "t2/thumb/ne-doit-pas-servir.webp", 0);
    assertNoWrites(() -> assertError(cover(CARD, String.valueOf(attachmentId)), 400, BAD_COVER));
    assertThat(LotBThumbnailStub.calls()).as("aucun appel à Symfony").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-018 — image jointe à la carte Y refusée sur la carte X, acceptée sur Y (IDOR entre cartes d'un même tableau)")
  void attachmentOfAnotherCardOfTheSameBoard() {
    LotBThumbnailStub.answerKey(5006, "t2/thumb/sans-miniature-3003.webp", 0);
    assertError(cover(CARD, "5006"), 400, BAD_COVER);
    assertThat(LotBThumbnailStub.calls()).isEmpty();
    Response r = cover(T2Fixture.CARD_C, "5006");
    assertStatus(r, 200);
    assertThat(json(r).get("coverAttachmentId").asInt()).isEqualTo(5006);
    assertThat(LotBThumbnailStub.calls(5006)).hasSize(1);
  }

  @ParameterizedTest(name = "coverAttachmentId = {0}")
  @ValueSource(
      strings = {
        "null", "0", "\"0\"", "\"\"", "false", "[]", "99999", "true", "[5002]", "\"abc\"", "-5"
      })
  @DisplayName(
      "SC-CARD-018 — « falsy » ou pièce jointe inexistante (dont les conversions true, [..], \"abc\", -5) : couverture image retirée, « cover_removed », aucun appel")
  void falsyOrMissingAttachmentRemovesTheCover(String raw) {
    long before = LotBCards.lastActivityId();
    Response r = cover(CARD, raw);
    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("coverAttachmentId").isNull()).isTrue();
    assertThat(card.get("coverImage").isNull()).isTrue();
    assertThat(card.get("cover").isNull()).isTrue();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "cover_removed", "[]", 1);
    assertThat(LotBThumbnailStub.calls()).isEmpty();
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.attachment WHERE id = 5001"))
        .as("l'image reste jointe à la carte")
        .isEqualTo(1);
  }

  @ParameterizedTest(name = "coverAttachmentId = {0}")
  @ValueSource(strings = {"5002", "\"5002\"", "\"5002abc\"", "5002.9", "\" 5002\""})
  @DisplayName(
      "SC-CARD-018 — coverAttachmentId converti comme (int) de PHP : \"5002\", \"5002abc\", 5002.9 désignent la pièce jointe 5002")
  void identifierIsConvertedLikePhp(String raw) {
    LotBThumbnailStub.answerNull(NO_THUMB);
    Response r = cover(CARD, raw);
    assertStatus(r, 200);
    assertThat(json(r).get("coverAttachmentId").asInt()).isEqualTo(NO_THUMB);
    assertThat(LotBThumbnailStub.calls(NO_THUMB)).hasSize(1);
  }

  // ------------------------------------------------------------------ SC-CARD-018 / 017 : couleur
  // et activité

  @Test
  @DisplayName(
      "SC-CARD-018 — image choisie sur une carte à couleur de couverture : la couleur est effacée (cover = null), une seule entrée « cover_set {image} »")
  void imageClearsTheColour() {
    LotBThumbnailStub.answerKey(5005, "t2/thumb/autre-carte.png", 0);
    long before = LotBCards.lastActivityId();
    Response r = cover(T2Fixture.CARD_B, "5005");
    assertStatus(r, 200);
    assertThat(json(r).get("cover").isNull()).isTrue();
    assertThat(BoardDatabase.scalar("SELECT cover FROM taskora.card WHERE id = 3002")).isNull();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.CARD_B);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "cover_set", "{\"image\":\"autre-carte.png\"}", 1);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"cover\":\"#fff\",\"coverAttachmentId\":5005}",
        "{\"coverAttachmentId\":5005,\"cover\":\"#fff\"}"
      })
  @DisplayName(
      "SC-CARD-018 — cover et coverAttachmentId dans la même requête : l'image l'emporte (ordre de traitement de Symfony), couleur nulle, une seule entrée")
  void imageWinsOverColourInTheSameRequest(String requestBody) {
    LotBThumbnailStub.answerKey(5005, "t2/thumb/autre-carte.png", 0);
    long before = LotBCards.lastActivityId();
    Response r = t2.updateCard(owner(), T2Fixture.CARD_B, requestBody);
    assertStatus(r, 200);
    assertThat(json(r).get("cover").isNull()).isTrue();
    assertThat(json(r).get("coverAttachmentId").asInt()).isEqualTo(5005);
    assertThat(LotBCards.typesSince(before, T2Fixture.CARD_B)).containsExactly("cover_set");
  }

  @Test
  @DisplayName(
      "SC-CARD-018 — même image renvoyée : aucune entrée d'historique, aucune écriture (l'appel à Symfony reste idempotent)")
  void sameImageWritesNothing() {
    LotBThumbnailStub.answerKey(5001, "t2/thumb/photo-couverture.png", 0);
    assertNoWrites(() -> assertStatus(cover(CARD, "5001"), 200));
  }

  @Test
  @DisplayName(
      "SC-CARD-018 — l'ordre des erreurs : un refus de pièce jointe l'emporte sur une priorité invalide placée après, sans appel à Symfony")
  void badCoverBeatsLaterErrors() {
    assertNoWrites(() ->
        assertError(
            t2.updateCard(owner(), CARD, "{\"priority\":\"critique\",\"coverAttachmentId\":5003}"),
            400,
            BAD_COVER));
    assertThat(LotBThumbnailStub.calls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-018 — accès : carte d'un autre tableau ou non-membre → 404 sans appel à Symfony")
  void accessIsCheckedBeforeAnyCall() {
    assertError(
        t2.updateCard(nonMember(), CARD, "{\"coverAttachmentId\":5002}"),
        404,
        "Ressource introuvable.");
    assertError(
        t2.updateCard(owner(), T2Fixture.CARD_B_1, "{\"coverAttachmentId\":5007}"),
        404,
        "Ressource introuvable.");
    assertThat(LotBThumbnailStub.calls()).isEmpty();
  }
}

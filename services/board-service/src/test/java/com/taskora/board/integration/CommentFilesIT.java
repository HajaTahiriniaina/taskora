package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.Json;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.StorageInspectionStub.Obj;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import com.taskora.board.support.T4Oracle;
import com.taskora.board.support.T4Oracle.Created;
import com.taskora.board.support.T4Oracle.Entry;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-007, SC-COMMENT-013 — fichiers postés dans un commentaire : clés trouvées dans le
 * contenu stocké, coupe à 50 avant le retrait des clés connues, inspection {@code POST
 * /internal/storage/inspect} (Symfony simulé par WireMock) AVANT la transaction, pièces jointes et
 * activités {@code attachment} écrites dans la transaction du commentaire (colonnes exactes,
 * activités R5 lues dans l'oracle) ; inspection impossible (5xx, 4xx, délai, réseau, corps non
 * conforme) → 503 et rien ; aucune clé inconnue → aucun appel ; aucune transaction ni verrou
 * pendant l'appel ; panne après l'écriture → rien.
 */
class CommentFilesIT extends T4ApiTestBase {
  private static final String UNAVAILABLE = "Service de fichiers indisponible, réessayez.";
  private static final LocalDateTime PARIS_NOW = LocalDateTime.of(2026, 11, 27, 11, 0, 0);
  private static final String NEW_IMAGE = T4Fixture.imageKey(1);
  private static final String NEW_FILE = T4Fixture.fileKey(2, "devis.pdf");
  private static final String ABSENT = T4Fixture.fileKey(3, "absent.pdf");

  private static String threeFiles() {
    return "<p>t4-secret-fichiers <img src=\"/uploads/"
        + NEW_IMAGE
        + "\" alt=\"capture.png\"><a href=\"/uploads/"
        + T4Fixture.KEY_KNOWN
        + "\">📎 connu.pdf</a> <a href=\"https://autre.exemple.test/uploads/"
        + ABSENT
        + "?v=1#x\">absent</a></p>";
  }

  private static Map<String, Obj> table(Object... keyThenObj) {
    Map<String, Obj> t = StorageInspectionStub.table();
    for (int i = 0; i < keyThenObj.length; i += 2) {
      t.put((String) keyThenObj[i], (Obj) keyThenObj[i + 1]);
    }
    return t;
  }

  // ------------------------------------------------------------------ nominal

  @Test
  @DisplayName(
      "SC-COMMENT-007 — 3 fichiers (nouveau, connu, absent du stockage) : 1 pièce jointe, inspection des 2 seules clés inconnues, réponse et colonnes exactes")
  void oneOfThree() {
    StorageInspectionStub.objects(table(NEW_IMAGE, new Obj("image/png", 48213), ABSENT, null));
    long activitiesBefore = lastActivityId();
    long attachmentsBefore = attachmentCount();

    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD, threeFiles()), 201);
    int commentId = body.get("id").asInt();

    List<LoggedRequest> calls = StorageInspectionStub.calls();
    assertThat(calls).hasSize(1);
    assertThat(calls.getFirst().getHeader("X-Internal-Secret"))
        .isEqualTo(BOARD_TO_ATTACHMENT_SECRET);
    assertThat(calls.getFirst().getHeader("Content-Type")).startsWith("application/json");
    assertThat(StorageInspectionStub.requestedKeys()).containsExactly(List.of(NEW_IMAGE, ABSENT));

    assertThat(attachmentCount()).isEqualTo(attachmentsBefore + 1);
    List<Map<String, Object>> rows = attachmentsOfComment(commentId);
    assertThat(rows).hasSize(1);
    Map<String, Object> a = rows.getFirst();
    assertThat(a.get("name")).isEqualTo("capture.png");
    assertThat(a.get("storage_key")).isEqualTo(NEW_IMAGE);
    assertThat(a.get("mime_type")).isEqualTo("image/png");
    assertThat(((Number) a.get("size")).longValue()).isEqualTo(48213);
    assertThat(a.get("created_at")).isEqualTo(PARIS_NOW);
    assertThat(((Number) a.get("card_id")).intValue()).isEqualTo(T4Fixture.CARD);
    assertThat(((Number) a.get("uploader_id")).intValue()).isEqualTo(Fixture.CARLA);
    assertThat(((Number) a.get("comment_id")).intValue()).isEqualTo(commentId);
    assertThat(a.get("thumb_key")).isNull();
    assertThat(a.get("preview_key")).isNull();

    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("id", ((Number) a.get("id")).intValue());
    expected.put("name", "capture.png");
    expected.put("url", "/uploads/" + NEW_IMAGE);
    expected.put("mime", "image/png");
    expected.put("size", 48213);
    expected.put("image", true);
    expected.put("thumbUrl", null);
    expected.put("ext", "png");
    expected.put("commentId", commentId);
    expected.put("uploader", carlaSummary());
    expected.put("createdAt", "2026-11-27T11:00:00+01:00");
    assertThat(body.get("attachments")).isEqualTo(JSON.readTree(Json.write(List.of(expected))));

    assertThat(activitiesAfter(activitiesBefore))
        .containsExactly(
            "attachment|{\"name\":\"capture.png\"}|"
                + Fixture.CARLA
                + "|"
                + T4Fixture.CARD
                + "|"
                + PARIS_NOW
                + "|null");

    List<Map<String, Object>> posted = brokerEvents("CommentPosted");
    assertThat(posted).hasSize(1);
    JsonNode p = JSON.readTree(String.valueOf(posted.getFirst().get("payload")));
    assertThat(ints(p.get("attachmentIds"))).containsExactly(((Number) a.get("id")).intValue());
    assertThat(String.valueOf(posted.getFirst().get("payload")))
        .as("ni nom ni clé dans l'événement")
        .doesNotContain("capture")
        .doesNotContain(NEW_IMAGE);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-007 — lien vers un fichier (pas une image) : image false, ext du nom, commentId, ordre de création = ordre du document")
  void fileLinkAndOrder() {
    StorageInspectionStub.objects(
        table(NEW_FILE, new Obj("application/pdf", 2048), NEW_IMAGE, new Obj("image/png", 10)));
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><a href=\"/uploads/"
                    + NEW_FILE
                    + "\">Devis.PDF</a><img src=\"/uploads/"
                    + NEW_IMAGE
                    + "\"></p>"),
            201);
    JsonNode atts = body.get("attachments");
    assertThat(atts).hasSize(2);
    assertThat(atts.get(0).get("name").asString()).isEqualTo("Devis.PDF");
    assertThat(atts.get(0).get("image").asBoolean()).isFalse();
    assertThat(atts.get(0).get("ext").asString()).isEqualTo("pdf");
    assertThat(atts.get(1).get("url").asString()).isEqualTo("/uploads/" + NEW_IMAGE);
    assertThat(atts.get(1).get("image").asBoolean()).isTrue();
    assertThat(atts.get(0).get("id").asInt()).isLessThan(atts.get(1).get("id").asInt());
    assertThat(StorageInspectionStub.requestedKeys()).containsExactly(List.of(NEW_FILE, NEW_IMAGE));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-007 — seules des clés connues (toutes cartes) : aucun appel d'inspection, aucune pièce jointe, 201")
  void onlyKnownKeysNoCall() {
    long before = attachmentCount();
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><a href=\"/uploads/"
                    + T4Fixture.KEY_KNOWN
                    + "\">a</a><img src=\"/uploads/"
                    + T4Fixture.KEY_PHOTO
                    + "\"></p>"),
            201);
    assertThat(body.get("attachments")).isEmpty();
    assertThat(StorageInspectionStub.calls()).isEmpty();
    assertThat(attachmentCount()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "CASSE-DE-CLE-T4 — clé égale à une clé connue selon la collation (rapport.pdf / Rapport.pdf) : connue, aucun appel, jamais 500")
  void knownUpToCase() {
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><a href=\"/uploads/" + T4Fixture.KEY_REPORT_OTHER_CASE + "\">r</a></p>"),
            201);
    assertThat(body.get("attachments")).isEmpty();
    assertThat(StorageInspectionStub.calls()).isEmpty();
  }

  @Test
  @DisplayName(
      "CASSE-DE-CLE-T4 — deux clés du même commentaire égales selon la collation : seule la première est inspectée et créée, jamais 500")
  void twoKeysUpToCase() {
    String first = T4Fixture.fileKey(9, "Doc.pdf");
    String second = T4Fixture.fileKey(9, "doc.pdf");
    StorageInspectionStub.objects(table(first, new Obj("application/pdf", 5)));
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><a href=\"/uploads/"
                    + first
                    + "\">A</a><a href=\"/uploads/"
                    + second
                    + "\">B</a></p>"),
            201);
    assertThat(StorageInspectionStub.requestedKeys()).containsExactly(List.of(first));
    assertThat(body.get("attachments")).hasSize(1);
    assertThat(body.get("attachments").get(0).get("name").asString()).isEqualTo("A");
  }

  // ------------------------------------------------------------------ oracle de bout en bout

  /** Insère les clés connues du contexte de l'oracle (pièces jointes de la carte héritée). */
  private static void insertOracleKnownKeys() {
    List<String> sql = new ArrayList<>();
    int id = 45001;
    for (String key : T4Oracle.entries().getFirst().context().knownKeys()) {
      sql.add(
          "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
              + " card_id, uploader_id) VALUES ("
              + id++
              + ", 'connu', '"
              + key
              + "', 'application/pdf', 1, '2026-12-01 11:00:00', "
              + T4Fixture.CARD_LEGACY
              + ", 1)");
    }
    BoardDatabase.rootExecute(sql);
  }

  static Stream<Entry> fileEntries() {
    return T4Oracle.entries().stream()
        .filter(Entry::ok)
        .filter(e -> !e.found().isEmpty())
        .filter(e -> !Set.of("fil-026", "fil-027", "fil-033").contains(e.id()))
        .filter(e -> e.context().authorId() == Fixture.ALICE);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("fileEntries")
  @DisplayName(
      "SC-COMMENT-007 / SC-COMMENT-013 — de bout en bout, chaque entrée « fichiers » de l'oracle : clés inspectées, pièces jointes (clé, nom, type, taille) et octets de activity.data identiques à Symfony")
  void sameFilesAsSymfony(Entry e) {
    insertOracleKnownKeys();
    Map<String, Obj> storage = StorageInspectionStub.table();
    for (T4Oracle.Found f : e.found()) {
      T4Oracle.Stored s = e.context().storage().get(f.key());
      storage.put(f.key(), s == null ? null : new Obj(s.type(), s.size()));
    }
    StorageInspectionStub.objects(storage);
    long activitiesBefore = lastActivityId();

    JsonNode body = ok(t4.comment(alice(), T4Fixture.CARD, e.input()), 201);

    List<List<String>> requested = StorageInspectionStub.requestedKeys();
    if (e.inspected().isEmpty()) {
      assertThat(requested).as("%s : aucun appel", e).isEmpty();
    } else {
      assertThat(requested).as("%s : clés inspectées", e).containsExactly(e.inspected());
    }
    List<String> actual = new ArrayList<>();
    for (Map<String, Object> a : attachmentsOfComment(body.get("id").asInt())) {
      actual.add(
          a.get("storage_key")
              + " | "
              + a.get("name")
              + " | "
              + a.get("mime_type")
              + " | "
              + a.get("size"));
    }
    List<String> expected = new ArrayList<>();
    List<String> expectedActivities = new ArrayList<>();
    for (Created c : e.created()) {
      expected.add(c.key() + " | " + c.name() + " | " + c.type() + " | " + c.size());
      expectedActivities.add(
          "attachment|"
              + c.activityData()
              + "|"
              + Fixture.ALICE
              + "|"
              + T4Fixture.CARD
              + "|"
              + PARIS_NOW
              + "|null");
    }
    assertThat(actual).as("%s : pièces jointes", e).containsExactlyElementsOf(expected);
    assertThat(activitiesAfter(activitiesBefore))
        .as("%s : activités (R5)", e)
        .containsExactlyElementsOf(expectedActivities);
    assertThat(body.get("attachments")).hasSize(e.created().size());
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — 60 clés dont les 10 premières connues (oracle fil-002) : coupe à 50 AVANT le retrait des connues → 40 inspectées, 40 pièces jointes")
  void sixtyKeysCutBeforeKnown() {
    Entry e = T4Oracle.entry("fil-002");
    insertOracleKnownKeys();
    Map<String, Obj> storage = StorageInspectionStub.table();
    e.context().storage().forEach((k, s) -> storage.put(k, new Obj(s.type(), s.size())));
    StorageInspectionStub.objects(storage);
    JsonNode body = ok(t4.comment(alice(), T4Fixture.CARD, e.input()), 201);
    List<List<String>> requested = StorageInspectionStub.requestedKeys();
    assertThat(requested).hasSize(1);
    assertThat(requested.getFirst()).hasSize(40).doesNotHaveDuplicates();
    assertThat(body.get("attachments")).hasSize(40);
    assertThat(attachmentsOfComment(body.get("id").asInt())).hasSize(40);
  }

  @Test
  @DisplayName(
      "H1-T4 — taille au-delà de 2 147 483 647 (oracle fil-033) : fichier ignoré, type de plus de 120 tronqué ; jamais 500")
  void sizeBeyondIntIgnored() {
    Entry e = T4Oracle.entry("fil-033");
    Map<String, Obj> storage = StorageInspectionStub.table();
    for (T4Oracle.Found f : e.found()) {
      T4Oracle.Stored s = e.context().storage().get(f.key());
      storage.put(f.key(), new Obj(s.type(), s.size()));
    }
    StorageInspectionStub.objects(storage);
    JsonNode body = ok(t4.comment(alice(), T4Fixture.CARD, e.input()), 201);
    List<Map<String, Object>> rows = attachmentsOfComment(body.get("id").asInt());
    assertThat(rows).hasSize(1);
    Created first = e.created().getFirst();
    assertThat(rows.getFirst().get("storage_key")).isEqualTo(first.key());
    assertThat(rows.getFirst().get("mime_type")).isEqualTo(first.type());
  }

  // ------------------------------------------------------------------ inspection impossible

  static Stream<Arguments> nonConformingAnswers() {
    String ok = "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":\"image/png\",\"size\":1}}}";
    return Stream.of(
        Arguments.of("500", 500, "{\"error\":\"Erreur interne du serveur.\"}"),
        Arguments.of("503", 503, "{\"error\":\"x\"}"),
        Arguments.of("401", 401, "{\"error\":\"Accès interne refusé.\"}"),
        Arguments.of("400", 400, "{\"error\":\"Le champ \\\"keys\\\" est invalide.\"}"),
        Arguments.of("404", 404, "{\"error\":\"x\"}"),
        Arguments.of("201 avec un corps valide", 201, ok),
        Arguments.of("corps non JSON", 200, "<html>ok</html>"),
        Arguments.of("corps vide", 200, ""),
        Arguments.of("objects absent", 200, "{}"),
        Arguments.of("objects liste", 200, "{\"objects\":[]}"),
        Arguments.of("objects chaîne", 200, "{\"objects\":\"x\"}"),
        Arguments.of("objects null", 200, "{\"objects\":null}"),
        Arguments.of("entrée manquante", 200, "{\"objects\":{}}"),
        Arguments.of(
            "entrée pour une autre clé seulement",
            200,
            "{\"objects\":{\"" + NEW_FILE + "\":{\"type\":\"image/png\",\"size\":1}}}"),
        Arguments.of(
            "type non chaîne",
            200,
            "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":1,\"size\":1}}}"),
        Arguments.of("type absent", 200, "{\"objects\":{\"" + NEW_IMAGE + "\":{\"size\":1}}}"),
        Arguments.of(
            "taille absente",
            200,
            "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":\"image/png\"}}}"),
        Arguments.of(
            "taille négative",
            200,
            "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":\"image/png\",\"size\":-1}}}"),
        Arguments.of(
            "taille décimale",
            200,
            "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":\"image/png\",\"size\":1.5}}}"),
        Arguments.of(
            "taille chaîne",
            200,
            "{\"objects\":{\"" + NEW_IMAGE + "\":{\"type\":\"image/png\",\"size\":\"1\"}}}"),
        Arguments.of("entrée chaîne", 200, "{\"objects\":{\"" + NEW_IMAGE + "\":\"x\"}}"),
        Arguments.of("entrée booléen", 200, "{\"objects\":{\"" + NEW_IMAGE + "\":false}}"),
        Arguments.of("entrée liste", 200, "{\"objects\":{\"" + NEW_IMAGE + "\":[]}}"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nonConformingAnswers")
  @DisplayName(
      "SC-COMMENT-013 — réponse d'inspection non conforme (statut ≠ 200, corps invalide, entrée manquante ou mal formée) → 503 exact, rien d'écrit (U10)")
  void nonConformingAnswer(String label, int status, String body) {
    StorageInspectionStub.raw(status, body, 0);
    assertNoWrites(() ->
        assertError(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p>t4-secret-x <img src=\"/uploads/" + NEW_IMAGE + "\"></p>"),
            503,
            UNAVAILABLE));
    assertThat(StorageInspectionStub.calls()).as(label).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — inspection plus longue que 3 s → 503 exact, rien d'écrit, réponse en moins de 6 s")
  void inspectionTimeout() {
    StorageInspectionStub.objectsAfter(table(NEW_IMAGE, new Obj("image/png", 1)), 4_500);
    long start = System.nanoTime();
    assertNoWrites(() ->
        assertError(
            t4.comment(carla(), T4Fixture.CARD, "<p><img src=\"/uploads/" + NEW_IMAGE + "\"></p>"),
            503,
            UNAVAILABLE));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(6));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — inspection répondue en 2 s (sous le délai de 3 s) : 201, la pièce jointe est créée")
  void slowButInTime() {
    StorageInspectionStub.objectsAfter(table(NEW_IMAGE, new Obj("image/png", 1)), 2_000);
    JsonNode body =
        ok(
            t4.comment(carla(), T4Fixture.CARD, "<p><img src=\"/uploads/" + NEW_IMAGE + "\"></p>"),
            201);
    assertThat(body.get("attachments")).hasSize(1);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("faults")
  @DisplayName(
      "SC-COMMENT-013 — panne réseau pendant l'inspection (connexion coupée, réponse tronquée) → 503 exact, rien d'écrit")
  void networkFault(Fault fault) {
    StorageInspectionStub.fault(fault);
    assertNoWrites(() ->
        assertError(
            t4.comment(carla(), T4Fixture.CARD, "<p><img src=\"/uploads/" + NEW_IMAGE + "\"></p>"),
            503,
            UNAVAILABLE));
  }

  static Stream<Fault> faults() {
    return Stream.of(
        Fault.CONNECTION_RESET_BY_PEER,
        Fault.EMPTY_RESPONSE,
        Fault.MALFORMED_RESPONSE_CHUNK,
        Fault.RANDOM_DATA_THEN_CLOSE);
  }

  // ------------------------------------------------------------------ aucun verrou pendant l'appel

  @Test
  @DisplayName(
      "SC-COMMENT-013 — pendant l'inspection, le compte board n'a aucune transaction ouverte et la ligne card n'est pas verrouillée (B-ADR-4 §5)")
  void noTransactionDuringInspection() throws Exception {
    StorageInspectionStub.objectsAfter(table(NEW_IMAGE, new Obj("image/png", 1)), 2_000);
    CompletableFuture<RawResponse> pending =
        CompletableFuture.supplyAsync(() ->
            raw(
                "POST",
                carla(),
                "/api/cards/" + T4Fixture.CARD + "/comments",
                content("<p><img src=\"/uploads/" + NEW_IMAGE + "\"></p>")));
    await().atMost(Duration.ofSeconds(5)).until(() -> !StorageInspectionStub.calls().isEmpty());

    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM information_schema.INNODB_TRX t"
                    + " JOIN information_schema.PROCESSLIST p ON p.ID = t.trx_mysql_thread_id"
                    + " WHERE p.USER = 'board'"))
        .as("aucune transaction InnoDB du compte board pendant l'appel réseau")
        .isZero();
    try (Connection c = BoardDatabase.rootConnection();
        Statement s = c.createStatement()) {
      c.setAutoCommit(false);
      s.execute("SELECT id FROM taskora.card WHERE id = " + T4Fixture.CARD + " FOR UPDATE NOWAIT");
      c.rollback();
    } catch (SQLException ex) {
      throw new AssertionError("la ligne card est verrouillée pendant l'inspection", ex);
    }
    assertThat(comments(T4Fixture.CARD)).as("rien d'écrit avant la réponse").hasSize(2);
    assertThat(pending.get().status()).isEqualTo(201);
  }

  // ------------------------------------------------------------------ panne après l'écriture

  @Test
  @DisplayName(
      "SC-COMMENT-007 — panne après l'écriture de la pièce jointe (activité refusée par la base) : transaction annulée, ni commentaire, ni pièce jointe, ni message")
  void failureAfterWritesRollsBack() {
    StorageInspectionStub.objects(table(NEW_IMAGE, new Obj("image/png", 1)));
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora.t4_test_fail_activity BEFORE INSERT ON taskora.activity"
                + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne injectée T4'"));
    try {
      Map<String, Object> before = BoardDatabase.dataFingerprint();
      Response r =
          t4.comment(
              carla(),
              T4Fixture.CARD,
              "<p>t4-secret-panne <img src=\"/uploads/" + NEW_IMAGE + "\"></p>");
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(500);
      assertThat(r.asString()).doesNotContain("panne injectée").doesNotContain("SQL");
      assertNothingWritten(before);
    } finally {
      BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.t4_test_fail_activity"));
    }
  }
}

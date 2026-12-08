package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/**
 * Base des tests de la tranche T4 : {@link T2ApiTestBase} (jeu de référence, jeu T2, horloge {@link
 * Fixture#NOW}, Symfony simulé, validation des réponses par le contrat) puis le jeu {@code
 * fixtures/board-t4.sql} ({@link T4Fixture}).
 *
 * <p><b>Droit {@code INSERT} sur {@code attachment}</b> : la base partagée est créée avec {@code
 * BOARD_GRANT_COMMENT_FILES=off} (état de T1–T3, prouvé par {@code BoardDbPrivilegesIT}). Les tests
 * de T4 accordent le droit comme le ferait {@code BOARD_GRANT_COMMENT_FILES=on} avant chaque test
 * et le retirent après, sauf si {@link #grantCommentFiles()} rend {@code false} (SC-COMMENT-022,
 * {@code CommentFilesGrantIT}).
 */
public abstract class T4ApiTestBase extends T2ApiTestBase {
  /** Appels REST des routes de T4 (réponses validées contre board-service.yaml). */
  protected final T4Requests t4 = new T4Requests(this);

  private static final String GRANT = "GRANT INSERT ON `taskora`.`attachment` TO 'board'@'%'";
  private static final String REVOKE = "REVOKE INSERT ON `taskora`.`attachment` FROM 'board'@'%'";

  /** {@code false} : le compte board n'a pas {@code INSERT} sur {@code attachment} (défaut off). */
  protected boolean grantCommentFiles() {
    return true;
  }

  @BeforeEach
  void loadT4Data() {
    T4Fixture.load();
    revokeCommentFiles();
    if (grantCommentFiles()) {
      BoardDatabase.rootExecute(List.of(GRANT));
    }
  }

  @AfterEach
  void restoreDefaultGrant() {
    revokeCommentFiles();
  }

  /** Retire {@code INSERT} sur {@code attachment} s'il est accordé (sinon MariaDB lève 1147). */
  protected static void revokeCommentFiles() {
    if (attachmentInsertGranted()) {
      BoardDatabase.rootExecute(List.of(REVOKE));
    }
  }

  /** Le compte board a-t-il {@code INSERT} sur {@code taskora.attachment} ? */
  protected static boolean attachmentInsertGranted() {
    return BoardDatabase.count(
            "SELECT COUNT(*) FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE = ?"
                + " AND TABLE_SCHEMA = 'taskora' AND TABLE_NAME = 'attachment'"
                + " AND PRIVILEGE_TYPE = 'INSERT'",
            "'board'@'%'")
        > 0;
  }

  // ------------------------------------------------------------------ jetons

  protected static String dan() {
    return TOKENS.identity(T4Fixture.DAN_EMAIL, T4Fixture.DAN);
  }

  protected static String danMartin() {
    return TOKENS.identity(T4Fixture.DAN_MARTIN_EMAIL, T4Fixture.DAN_MARTIN);
  }

  protected static String elodie() {
    return TOKENS.identity(T4Fixture.ELODIE_EMAIL, T4Fixture.ELODIE);
  }

  // ------------------------------------------------------------------ corps

  /** {@code {"content": <s>}} (chaîne JSON échappée). */
  protected static String content(String s) {
    return "{\"content\":" + Json.write(s) + "}";
  }

  // ------------------------------------------------------------------ lectures SQL

  /** Lignes {@code comment} de la carte (id croissant). */
  protected static List<Map<String, Object>> comments(int cardId) {
    return BoardDatabase.query(
        "SELECT id, content, created_at, card_id, author_id, external_author"
            + " FROM taskora.comment WHERE card_id = ? ORDER BY id",
        cardId);
  }

  /** Ligne {@code comment}, ou {@code null}. */
  protected static Map<String, Object> commentRow(long commentId) {
    List<Map<String, Object>> rows =
        BoardDatabase.query(
            "SELECT id, content, created_at, card_id, author_id, external_author"
                + " FROM taskora.comment WHERE id = ?",
            commentId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /** Lignes {@code attachment} d'un commentaire (id croissant), toutes colonnes. */
  protected static List<Map<String, Object>> attachmentsOfComment(long commentId) {
    return BoardDatabase.query(
        "SELECT id, name, storage_key, mime_type, size, created_at, card_id, uploader_id,"
            + " comment_id, thumb_key, preview_key FROM taskora.attachment WHERE comment_id = ?"
            + " ORDER BY id",
        commentId);
  }

  /** Nombre total de pièces jointes. */
  protected static long attachmentCount() {
    return BoardDatabase.count("SELECT COUNT(*) FROM taskora.attachment");
  }

  /** Plus grand id d'activité (0 sans ligne). */
  protected static long lastActivityId() {
    return BoardDatabase.count("SELECT COALESCE(MAX(id), 0) FROM taskora.activity");
  }

  /** Activités écrites après {@code afterId} : « type|data|actor_id|card_id|created_at ». */
  protected static List<String> activitiesAfter(long afterId) {
    List<String> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT type, data, actor_id, card_id, created_at, external_actor"
                + " FROM taskora.activity WHERE id > ? ORDER BY id",
            afterId)) {
      out.add(
          r.get("type")
              + "|"
              + r.get("data")
              + "|"
              + r.get("actor_id")
              + "|"
              + r.get("card_id")
              + "|"
              + r.get("created_at")
              + "|"
              + r.get("external_actor"));
    }
    return out;
  }

  /** Payloads JSON de l'outbox pour une destination, par id croissant. */
  protected static List<JsonNode> outboxPayloads(String destination) {
    List<JsonNode> out = new ArrayList<>();
    for (Map<String, Object> m : outbox(destination)) {
      out.add(JSON.readTree(String.valueOf(m.get("payload"))));
    }
    return out;
  }

  /** Messages {@code NotificationRequested} de type {@code card_comment} de l'outbox. */
  protected static List<JsonNode> commentNotifications() {
    return outboxPayloads("symfony-notifications").stream()
        .filter(n -> "card_comment".equals(n.path("type").asString()))
        .toList();
  }

  /** Événements de domaine ({@code broker}) d'un type, par id croissant. */
  protected static List<Map<String, Object>> brokerEvents(String type) {
    return outbox("broker").stream().filter(m -> type.equals(m.get("type"))).toList();
  }

  /** Identifiants d'un tableau JSON d'entiers. */
  protected static List<Integer> ints(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(n -> out.add(n.asInt()));
    return out;
  }

  /** Attend exactement {@code status} et rend le corps JSON. */
  protected static JsonNode ok(Response r, int status) {
    assertStatus(r, status);
    return json(r);
  }

  /** Corps attendu d'un {@code UserSummary} (Presenter::user). */
  protected static Map<String, Object> user(int id, String name, String email, String color) {
    Map<String, Object> u = new LinkedHashMap<>();
    u.put("id", id);
    u.put("name", name);
    u.put("email", email);
    u.put("avatarColor", color);
    return u;
  }

  /** Alice Martin (jeu de référence). */
  protected static Map<String, Object> aliceSummary() {
    return user(Fixture.ALICE, "Alice Martin", Fixture.ALICE_EMAIL, "#6366f1");
  }

  /** Carla Membre (jeu de référence). */
  protected static Map<String, Object> carlaSummary() {
    return user(Fixture.CARLA, "Carla Membre", Fixture.CARLA_EMAIL, "#14b8a6");
  }

  /** Assertion : aucune pièce jointe, aucun commentaire, aucune activité ni message ajoutés. */
  protected static void assertNothingWritten(Map<String, Object> fingerprintBefore) {
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(fingerprintBefore);
  }
}

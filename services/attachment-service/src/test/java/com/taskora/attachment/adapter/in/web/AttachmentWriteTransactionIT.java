package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-046 (critique) — historique et outbox dans la transaction : colonnes exactes de {@code
 * taskora.activity} (encodage Doctrine, heure murale de Paris, {@code external_actor} nul),
 * événement {@code HELD} sans nom ni clé, rollback complet quand l'insertion de l'activité échoue
 * (ajout comme suppression, 500).
 */
class AttachmentWriteTransactionIT extends T2WebTestBase {
  private static final String ACCENTED = "Échéancier été.pdf";

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static byte[] pdf() {
    try {
      return Files.readAllBytes(PhpOracle.corpus("pdf-minimal.pdf"));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static void failActivityInserts() {
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER att_t2_fail BEFORE INSERT ON taskora.activity FOR EACH ROW SIGNAL"
                + " SQLSTATE '45000' SET MESSAGE_TEXT = 'echec de test'"));
  }

  private static void restoreActivityInserts() {
    AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t2_fail"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — ajout : activité (card_id, actor_id, type, data, created_at) exacte, created_at identique à"
          + " celui de la ligne, external_actor nul ; événement AttachmentAdded HELD sans nom ni clé")
  void additionRecordsActivityAndEvent() {
    int outbox = T2Data.outbox().size();
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, ACCENTED, "application/pdf", pdf());
    assertThat(r.status()).isEqualTo(201);
    long id = r.json().get("id").asLong();
    Map<String, Object> row = T2Data.row(id);
    Map<String, Object> act = T2Data.activities(T2Data.CARD).getLast();
    assertThat(act.get("card_id")).isEqualTo(T2Data.CARD);
    assertThat(act.get("actor_id")).isEqualTo(T2Data.ALICE);
    assertThat(act.get("type")).isEqualTo("attachment");
    assertThat(act.get("data"))
        .isEqualTo("{\"name\":\"\\u00c9ch\\u00e9ancier \\u00e9t\\u00e9.pdf\"}");
    assertThat(act.get("external_actor")).isNull();
    assertThat(act.get("created_at")).isEqualTo(row.get("created_at"));

    List<Map<String, Object>> events = T2Data.outbox();
    assertThat(events).hasSize(outbox + 1);
    Map<String, Object> e = events.getLast();
    assertThat(e.get("type")).isEqualTo("AttachmentAdded");
    assertThat(e.get("destination")).isEqualTo("broker");
    assertThat(e.get("status")).isEqualTo("HELD");
    assertThat(((Number) e.get("aggregate_id")).longValue()).isEqualTo(id);
    assertThat((String) e.get("event_id")).matches("^[0-9a-f-]{36}$");
    JsonNode payload = PhpOracle.JSON.readTree((String) e.get("payload"));
    assertThat(payload.get("attachmentId").asLong()).isEqualTo(id);
    assertThat(payload.get("cardId").asInt()).isEqualTo(T2Data.CARD);
    assertThat(payload.get("actorId").asInt()).isEqualTo(T2Data.ALICE);
    assertThat((String) e.get("payload"))
        .doesNotContain("cheancier")
        .doesNotContain((String) row.get("storage_key"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — suppression : activité attachment_removed avec « / » échappé en « \\/ » (encodage Doctrine) ;"
          + " événement AttachmentRemoved HELD sans nom ni clé")
  void removalRecordsActivityAndEvent() {
    String key = T1Data.key("legacy.pdf");
    T2Data.attachmentBy(9950, T2Data.CARD, "Plan/été.pdf", key, T2Data.ALICE);
    T1Data.local().put(key, pdf());
    int outbox = T2Data.outbox().size();
    assertThat(deleteAs(T2Data.ALICE, 9950).status()).isEqualTo(204);
    Map<String, Object> act = T2Data.activities(T2Data.CARD).getLast();
    assertThat(act.get("type")).isEqualTo("attachment_removed");
    assertThat(act.get("data")).isEqualTo("{\"name\":\"Plan\\/\\u00e9t\\u00e9.pdf\"}");
    assertThat(act.get("actor_id")).isEqualTo(T2Data.ALICE);
    assertThat(act.get("external_actor")).isNull();
    List<Map<String, Object>> events = T2Data.outbox();
    assertThat(events).hasSize(outbox + 1);
    Map<String, Object> e = events.getLast();
    assertThat(e.get("type")).isEqualTo("AttachmentRemoved");
    assertThat(e.get("status")).isEqualTo("HELD");
    assertThat(((Number) e.get("aggregate_id")).longValue()).isEqualTo(9950L);
    assertThat((String) e.get("payload")).doesNotContain("Plan").doesNotContain(key);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — insertion de l'activité en échec à l'ajout : 500 « Erreur interne du serveur. », ni ligne, ni"
          + " activité, ni événement")
  void additionRollsBack() {
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    failActivityInserts();
    try {
      Resp r = postFile(T2Data.ALICE, T2Data.CARD, "echec.pdf", "application/pdf", pdf());
      assertJsonError(r, 500, INTERNAL);
      assertThat(r.text()).doesNotContain("echec de test").doesNotContain("45000");
    } finally {
      restoreActivityInserts();
    }
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — insertion de l'activité en échec à la suppression : 500, la ligne reste, aucun événement,"
          + " aucun objet supprimé")
  void removalRollsBack() {
    String key = T1Data.key("garde.pdf");
    T2Data.attachmentBy(9951, T2Data.CARD, "garde.pdf", key, T2Data.ALICE);
    T1Data.local().put(key, pdf());
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    failActivityInserts();
    try {
      assertJsonError(deleteAs(T2Data.ALICE, 9951), 500, INTERNAL);
    } finally {
      restoreActivityInserts();
    }
    assertThat(T2Data.row(9951)).isNotNull();
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
    assertThat(storage().exists(key)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — renommage : une seule écriture UPDATE name, aucune activité, aucun événement (parité)")
  void renameWritesNoActivity() {
    String key = T1Data.key("renomme.pdf");
    T2Data.attachmentBy(9952, T2Data.CARD, "avant.pdf", key, T2Data.ALICE);
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    assertThat(patch(T2Data.ALICE, 9952, "{\"name\":\"apres\"}").status()).isEqualTo(200);
    assertThat(T2Data.row(9952).get("name")).isEqualTo("apres.pdf");
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
  }
}

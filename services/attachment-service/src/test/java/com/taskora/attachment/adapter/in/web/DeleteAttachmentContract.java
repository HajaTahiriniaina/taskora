package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2WebTestBase;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-013 (critique) — {@code DELETE /api/attachments/{id}} commun aux deux pilotes : 204
 * sans corps, activité et événement dans la transaction, couverture remise à NULL par la clé
 * étrangère, suppression des objets après validation en un seul {@code deleteMany}, exclusions ;
 * DV-18 (ligne disparue : 404, rollback).
 */
abstract class DeleteAttachmentContract extends T2WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9900);
  private static final byte[] BYTES = "octets".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  /** Pièce jointe avec original, miniature et aperçu écrits dans le stockage. */
  private int seed(String name, boolean thumb, boolean preview) {
    int id = IDS.incrementAndGet();
    String key = T1Data.key("o" + id + ".pdf");
    String thumbKey = thumb ? T1Data.key("thumb.webp") : null;
    String previewKey = preview ? T1Data.key("preview.pdf") : null;
    T2Data.attachmentBy(id, T2Data.CARD, name, key, T2Data.ALICE, thumbKey, previewKey);
    T1Data.Store store = storage().store();
    store.put(key, BYTES);
    if (thumb) {
      store.put(thumbKey, BYTES);
    }
    if (preview) {
      store.put(previewKey, BYTES);
    }
    return id;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — suppression par l'auteur : 204 sans corps, ligne supprimée, original, miniature et aperçu"
          + " supprimés du stockage en un seul deleteMany, couverture remise à NULL")
  void nominal() {
    int id = seed("Échéancier été.pdf", true, true);
    Map<String, Object> row = T2Data.row(id);
    T2Data.setCover(T2Data.CARD, id);
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    T1Instrumentation.reset();
    LocalDateTime start = LocalDateTime.now(PARIS);
    Resp r = deleteAs(T2Data.ALICE, id);
    assertThat(r.status()).isEqualTo(204);
    assertThat(r.body()).isEmpty();
    assertThat(T2Data.row(id)).isNull();
    for (String column : List.of("storage_key", "thumb_key", "preview_key")) {
      assertThat(storage().exists((String) row.get(column))).as(column).isFalse();
    }
    assertThat(T1Instrumentation.storageCalls()).containsExactly("deleteMany");
    assertThat(T2Data.cover(T2Data.CARD)).as("couverture").isNull();
    assertThat(T2Data.activityCount()).isEqualTo(acts + 1);
    Map<String, Object> last = T2Data.activities(T2Data.CARD).getLast();
    assertThat(last.get("type")).isEqualTo("attachment_removed");
    assertThat(last.get("data"))
        .isEqualTo("{\"name\":\"\\u00c9ch\\u00e9ancier \\u00e9t\\u00e9.pdf\"}");
    assertThat(last.get("actor_id")).isEqualTo(T2Data.ALICE);
    assertThat(((java.sql.Timestamp) last.get("created_at")).toLocalDateTime())
        .isBetween(start.minusSeconds(2), LocalDateTime.now(PARIS).plusSeconds(2));
    assertThat(T2Data.outbox()).hasSize(outbox + 1);
    assertThat(T2Data.outbox().getLast().get("type")).isEqualTo("AttachmentRemoved");
    assertThat(T2Data.outbox().getLast().get("status")).isEqualTo("HELD");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — pièce sans miniature ni aperçu, et clés « 0 » ou vides exclues : seul l'original est supprimé"
          + " (un deleteMany) et la suppression réussit")
  void emptyAndZeroKeysAreExcluded() {
    int id = seed("simple.pdf", false, false);
    AttachmentDatabase.rootExecute(
        List.of(
            "UPDATE taskora.attachment SET thumb_key = '0', preview_key = '' WHERE id = " + id));
    String key = (String) T2Data.row(id).get("storage_key");
    T1Instrumentation.reset();
    assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(204);
    assertThat(storage().exists(key)).isFalse();
    assertThat(T1Instrumentation.storageCalls()).containsExactly("deleteMany");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — pièce jointe d'un commentaire (comment_id non nul) : la ligne et la miniature sont supprimées,"
          + " l'original reste dans le stockage (AF26)")
  void commentAttachmentKeepsOriginal() {
    int id = seed("commentaire.pdf", true, false);
    T2Data.commentOf(id, T2Data.CARD, T2Data.ALICE);
    Map<String, Object> row = T2Data.row(id);
    assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(204);
    assertThat(T2Data.row(id)).isNull();
    assertThat(storage().exists((String) row.get("thumb_key"))).isFalse();
    assertThat(storage().exists((String) row.get("storage_key"))).as("original conservé").isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — pièce inexistante : 404 « Ressource introuvable. », aucune activité, aucun appel au stockage")
  void missing() {
    long acts = T2Data.activityCount();
    T1Instrumentation.reset();
    assertJsonError(deleteAs(T2Data.ALICE, 9899), 404, NOT_FOUND);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — DV-18 : ligne disparue entre le contrôle et l'écriture (supprimée par un déclencheur"
          + " pendant l'activité) : 404, rollback sans activité, aucun objet supprimé")
  void rowVanishedBeforeDelete() {
    int id = seed("fantome.pdf", true, false);
    Map<String, Object> row = T2Data.row(id);
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER att_t2_vanish BEFORE INSERT ON taskora.activity FOR EACH ROW"
                + " DELETE FROM taskora.attachment WHERE id = "
                + id));
    try {
      T1Instrumentation.reset();
      Resp r = deleteAs(T2Data.ALICE, id);
      assertJsonError(r, 404, NOT_FOUND);
      assertThat(T1Instrumentation.storageCalls()).isEmpty();
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t2_vanish"));
    }
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
    assertThat(storage().exists((String) row.get("storage_key"))).isTrue();
    assertThat(storage().exists((String) row.get("thumb_key"))).isTrue();
    // Témoin : le rollback a gardé la ligne, qui se supprime normalement sans le déclencheur.
    assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(204);
  }
}

package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-048 — {@code GET /api/cards/{id}/attachments} : ordre {@code created_at} décroissant
 * puis {@code id} décroissant, chaque élément = {@code AttachmentView} aux octets de {@code
 * json_encode} (options 15), {@code []} pour une carte sans pièce jointe, une seule requête de
 * liste, aucun cache.
 */
class ListAttachmentsIT extends T2WebTestBase {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
    // 9601 et 9602 : même created_at ; 9603 : commentaire, auteur supprimé ; 9604 : plus récente,
    // nom accentué avec barre ; 9605 : plus ancienne, importée de Trello (sans auteur, miniature).
    seed(9601, "premiere.pdf", T2Data.ALICE, "2026-12-01 10:00:00", null);
    seed(9602, "seconde.pdf", T2Data.BOB, "2026-12-01 10:00:00", null);
    seed(9603, "commentaire.pdf", null, "2026-11-30 09:00:00", null);
    T2Data.commentOf(9603, T2Data.CARD, T2Data.ALICE);
    seed(
        9604,
        "Échéancier/été.pdf",
        T2Data.CARLA,
        "2026-12-02 11:30:15",
        "2026/12/" + "a".repeat(32) + "/thumb.webp");
    seed(9605, "trello.png", null, "2025-03-04 05:06:07", null);
  }

  private static void seed(int id, String name, Integer uploader, String createdAt, String thumb) {
    T2Data.attachmentBy(
        id, T2Data.CARD, name, T1Data.key("l" + id + ".pdf"), uploader, thumb, null);
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET created_at = '" + createdAt + "' WHERE id = " + id));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static String expected(int... ids) {
    return java.util.Arrays.stream(ids)
        .boxed()
        .map(T2Data::expectedJson)
        .collect(Collectors.joining(",", "[", "]"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-048 — tableau trié created_at décroissant puis id décroissant, octets identiques à Presenter::attachment"
          + " (auteur supprimé : uploader null, commentaire, miniature, nom accentué avec barre)")
  void orderedAndExact() {
    Resp r = listAs(T2Data.CARLA, T2Data.CARD);
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.text()).isEqualTo(expected(9604, 9602, 9601, 9603, 9605));
    assertThat(r.json().get(0).get("name").asString()).isEqualTo("Échéancier/été.pdf");
    assertThat(r.json().get(3).get("uploader").isNull()).isTrue();
    assertThat(r.json().get(3).get("commentId").isNull()).isFalse();
  }

  @Test
  @DisplayName("SC-ATTACH-048 — carte sans pièce jointe : [] (200)")
  void emptyCard() {
    Resp r = listAs(T2Data.ALICE, T2Data.CARD_ARCHIVED);
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.text()).isEqualTo("[]");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-048 — une seule requête de liste (avec l'accès et l'auteur : 3 requêtes au plus) et aucun cache :"
          + " une modification en base est visible à l'appel suivant")
  void oneQueryAndNoCache() {
    T1Instrumentation.reset();
    assertThat(listAs(T2Data.ALICE, T2Data.CARD).status()).isEqualTo(200);
    assertThat(T1Instrumentation.sqlCount()).isLessThanOrEqualTo(3);
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET name = 'modifie.pdf' WHERE id = 9605"));
    assertThat(listAs(T2Data.ALICE, T2Data.CARD).text()).contains("modifie.pdf");
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET name = 'trello.png' WHERE id = 9605"));
  }
}

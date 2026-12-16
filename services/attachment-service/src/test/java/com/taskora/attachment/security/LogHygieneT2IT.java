package com.taskora.attachment.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-028 (volet T2, critique) — hygiène des journaux sur les 5 opérations : après des
 * succès, des refus (401, 403, 404, 400, 405) et une erreur 500 (insertion d'activité en échec), la
 * sortie du service ne contient ni nom de fichier (envoyé ou de renommage), ni clé de stockage ou
 * de miniature, ni URL présignée ou signature, ni jeton, ni adresse, ni valeur sentinelle, ni trace
 * de pile, à aucun niveau. Complète {@code LogHygieneIT} et {@code LogHygieneWebIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneT2IT extends T2WebTestBase {
  private static final String RENAMED = "Nom-secret-renomme-" + Sentinels.hex(4);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — 5 opérations de T2, succès, refus et erreur 500 : aucun nom, clé, URL signée, jeton, adresse ni"
          + " trace de pile dans les journaux")
  void nothingSensitiveInLogs(CapturedOutput output) {
    String name = Sentinels.FILE_NAME;
    Resp created =
        postFile(T2Data.ALICE, T2Data.CARD, name, "image/png", T2Images.noisePng(1000, 800));
    assertThat(created.status()).isEqualTo(201);
    String url = created.json().get("url").asString();
    String thumb = created.json().get("thumbUrl").asString();
    long id = created.json().get("id").asLong();
    String token = T2Data.token(T2Data.ALICE);
    String expired = Jwt.expired(T1Data.email(T2Data.ALICE));

    assertThat(listAs(T2Data.ALICE, T2Data.CARD).status()).isEqualTo(200);
    assertThat(postUpload(T2Data.ALICE, name, "text/plain", ascii("texte")).status())
        .isEqualTo(201);
    assertThat(patch(T2Data.ALICE, id, "{\"name\":\"" + RENAMED + "\"}").status()).isEqualTo(200);
    // refus
    assertThat(patch(T2Data.CARLA, id, "{\"name\":\"x\"}").status()).isEqualTo(403);
    assertThat(deleteAs(T2Data.EVE, id).status()).isEqualTo(404);
    assertThat(postFile(T2Data.EVE, T2Data.CARD, name, "text/plain", ascii("x")).status())
        .isEqualTo(404);
    assertThat(
            T2Http.body(
                    port, "POST", attachmentsOf(T2Data.CARD), token, "text/plain", "x".getBytes())
                .status())
        .isEqualTo(400);
    assertThat(
            T2Http.body(port, "GET", attachmentsOf(T2Data.CARD), expired, null, new byte[0])
                .status())
        .isEqualTo(401);
    RawHttp.send(port, "PUT", "/api/uploads", "Content-Length: 0");
    RawHttp.send(port, "GET", "/api/attachments/abc", "Authorization: Bearer " + token);
    // erreur 500 : activité en échec
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER att_t2_log_fail BEFORE INSERT ON taskora.activity FOR EACH ROW SIGNAL"
                + " SQLSTATE '45000' SET MESSAGE_TEXT = 'echec-sentinelle-journal'"));
    try {
      assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(500);
      assertThat(postFile(T2Data.ALICE, T2Data.CARD, name, "text/plain", ascii("y")).status())
          .isEqualTo(500);
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t2_log_fail"));
    }
    assertThat(deleteAs(T2Data.ALICE, id).status()).isEqualTo(204);

    String logs = output.getAll();
    assertThat(logs)
        .doesNotContain(name)
        .doesNotContain(RENAMED)
        .doesNotContain(url.substring("/uploads/".length()))
        .doesNotContain(thumb.substring("/uploads/".length()))
        .doesNotContain(url.substring(url.lastIndexOf('/') + 1))
        .doesNotContain("thumb.webp")
        .doesNotContain("X-Amz-Signature")
        .doesNotContain("X-Amz-Credential")
        .doesNotContain(token)
        .doesNotContain(expired)
        .doesNotContain(T1Data.email(T2Data.ALICE))
        .doesNotContain(T1Data.email(T2Data.EVE))
        .doesNotContain("echec-sentinelle-journal")
        .doesNotContain("\n\tat ")
        .doesNotContain("Caused by:");
    for (String secret : Sentinels.secrets()) {
      assertThat(logs).as("sentinelle").doesNotContain(secret);
    }
  }
}

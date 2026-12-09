package com.taskora.attachment.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1WebTestBase;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-028 (critique) — hygiène des journaux de la diffusion (T1) : après une série de
 * requêtes réussies et refusées sur {@code /uploads} et {@code /content} (S3), la sortie du service
 * ne contient ni clé de stockage, ni nom de fichier, ni URL présignée ou signature, ni jeton, ni
 * identifiant d'utilisateur ou adresse, ni trace de pile ; une erreur 500 n'émet qu'un événement
 * sans détail. Complète {@code LogHygieneIT} (non modifiable).
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneWebIT extends T1WebTestBase {
  private static final String NAME = "Dossier-confidentiel-Dupont.pdf";
  private static final byte[] BYTES = "octets".getBytes(StandardCharsets.US_ASCII);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    T1Data.s3();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — succès et refus sur /uploads et /content : aucune clé, aucun nom, aucune URL"
          + " signée, aucun jeton, aucune adresse, aucune trace de pile dans les journaux")
  void nothingSensitiveInLogs(CapturedOutput output) {
    String key = T1Data.key(NAME);
    T1Data.attachment(9920, 9501, NAME, key, BYTES.length);
    T1Data.s3().put(key, BYTES);
    String slash = T1Data.key("x.pdf");
    T1Data.attachment(9921, 9501, "Secret/Nom.pdf", slash, 1);
    String token = T1Data.token(T1Data.ALICE);
    String expired = Jwt.expired(T1Data.email(T1Data.ALICE));

    Response redirect = get(upload(key));
    String signed = redirect.header("Location");
    get(upload(key) + "?download=1");
    get(upload(key) + "?download=abc");
    get(upload(slash));
    get(upload(T1Data.key("absente.pdf")));
    get(upload("../../etc/passwd"));
    getAs(T1Data.ALICE, content(9920));
    getAs(T1Data.EVE, content(9920));
    getAs(T1Data.ALICE, content("abc"));
    get(content(9920));
    get(content(9920), "Authorization: Bearer " + expired);
    get(content(9920), "Authorization: Bearer " + token + "x");

    String logs = output.getAll();
    String signature = URI.create(signed).getRawQuery();
    assertThat(logs)
        .doesNotContain(key)
        .doesNotContain(key.substring(key.indexOf('/', 8)))
        .doesNotContain(NAME)
        .doesNotContain("Secret/Nom")
        .doesNotContain("X-Amz-Signature")
        .doesNotContain("X-Amz-Credential")
        .doesNotContain(signature.substring(0, 40))
        .doesNotContain(token)
        .doesNotContain(expired)
        .doesNotContain(T1Data.email(T1Data.ALICE))
        .doesNotContain(T1Data.email(T1Data.EVE))
        .doesNotContain("response-content-disposition")
        .doesNotContain("\n\tat ")
        .doesNotContain("Caused by:");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — une erreur 500 (nom invalide, parité AF31) est journalisée sans le nom, sans la"
          + " clé et sans pile")
  void error500IsLoggedWithoutDetail(CapturedOutput output) {
    String key = T1Data.key("y.pdf");
    T1Data.attachment(9922, 9501, "Nom/Interdit-Secret.pdf", key, 1);
    assertThat(get(upload(key)).status()).isEqualTo(500);
    assertThat(output.getAll())
        .doesNotContain("Interdit-Secret")
        .doesNotContain(key)
        .doesNotContain("\n\tat ");
  }
}

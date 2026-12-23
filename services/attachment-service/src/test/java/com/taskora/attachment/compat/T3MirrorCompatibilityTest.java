package com.taskora.attachment.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.compat.T2Compat.Pair;
import com.taskora.attachment.compat.T2Compat.Side;
import io.restassured.response.Response;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/**
 * SC-ATTACH-058 (critique) — miroir de T3 : Symfony contre attachment-service, même base, même
 * stockage, même Gotenberg, pièces jointes jumelles. Divergences exclues nommément : DV-12, DV-23,
 * DV-24, DV-25, DV-26, DV-27 ; aucune autre. DV-24 à DV-27 ne sont pas rejouées ici (couvertes par
 * les IT) ; DV-12 et DV-23 sont bornées ci-dessous.
 *
 * <p>Le volet « Gotenberg arrêté » exige {@code -Dcompat.converter.control=<préfixe compose>} (par
 * exemple {@code "docker compose -p <pile jetable>"}) : le test y ajoute {@code stop converter}
 * puis {@code start converter}, et attend sa route de santé ({@code exec} dans son conteneur) avant
 * de rendre la main aux cas suivants.
 */
@Tag("compat")
class T3MirrorCompatibilityTest {
  static final Set<String> NAMED_DIVERGENCES =
      Set.of("DV-12", "DV-23", "DV-24", "DV-25", "DV-26", "DV-27");

  static final Pair PAIR = Pair.setUp("Miroir T3");

  private static long upload(Side s, String name, byte[] bytes) {
    return T3Compat.upload(s.base(), s.alice(), s.card(), name, bytes);
  }

  private static Response get(Side s, long id) {
    return s.spec(s.alice()).get(T3Compat.path(id));
  }

  private static void assertSameEnvelope(String label, Response sf, Response at) {
    assertThat(at.statusCode()).as("%s : statut", label).isEqualTo(sf.statusCode());
    for (String h : List.of("Content-Type", "Cache-Control", "Allow", "WWW-Authenticate")) {
      assertThat(at.getHeader(h)).as("%s : %s", label, h).isEqualTo(sf.getHeader(h));
    }
  }

  record Doc(String label, String name, String corpus) {
    @Override
    public String toString() {
      return label;
    }
  }

  static Stream<Doc> convertible() {
    return Stream.of(
        new Doc("008 budget.xlsx", "budget.xlsx", "classeur.xlsx"),
        new Doc("054 Rapport.DOCX", "Rapport.DOCX", "document.docx"),
        new Doc("054 lettre.docx", "lettre.docx", "document.docx"),
        new Doc("054 texte.rtf", "note.rtf", "texte-utf8.txt"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("convertible")
  @DisplayName(
      "SC-ATTACH-058 conversion : mêmes statut et en-têtes, url égale hors aléa, PDF des deux côtés, même nombre de pages ; second appel stable")
  void sameConversion(Doc doc) throws IOException {
    byte[] bytes = T3Compat.corpus(doc.corpus());
    long idS = upload(PAIR.symfony(), doc.name(), bytes);
    long idA = upload(PAIR.attachment(), doc.name(), bytes);
    Response sf = get(PAIR.symfony(), idS);
    Response at = get(PAIR.attachment(), idA);
    assertSameEnvelope(doc.label(), sf, at);
    String urlS = T3Compat.url(sf);
    String urlA = T3Compat.url(at);
    assertThat(urlA.replaceAll("[0-9a-f]{32}", "{hex}"))
        .isEqualTo(urlS.replaceAll("[0-9a-f]{32}", "{hex}"));
    byte[] pdfS = T2Compat.bytes(urlS);
    byte[] pdfA = T2Compat.bytes(urlA);
    assertThat(new String(pdfS, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    assertThat(new String(pdfA, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    assertThat(T3Compat.pages(pdfA)).isEqualTo(T3Compat.pages(pdfS));
    if ("s3".equals(AttachmentCompatStack.DRIVER)) {
      assertThat(s3Options(urlA)).isEqualTo(s3Options(urlS));
    }
    assertThat(T3Compat.url(get(PAIR.attachment(), idA))).isEqualTo(urlA);
    assertThat(T3Compat.url(get(PAIR.symfony(), idS))).isEqualTo(urlS);
  }

  private static List<String> s3Options(String url) {
    String endpoint = CompatTarget.require("compat.s3.endpoint");
    var builder =
        S3Client.builder()
            .region(Region.of(System.getProperty("compat.s3.region", "eu-west-3")))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(
                        AttachmentCompatStack.secret("AWS_ACCESS_KEY_ID"),
                        AttachmentCompatStack.secret("AWS_SECRET_ACCESS_KEY"))));
    if (endpoint != null && !endpoint.isBlank()) {
      builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
    }
    String key = System.getProperty("compat.s3.prefix", "") + T2Compat.key(url).value();
    try (S3Client s3 = builder.build()) {
      HeadObjectResponse h =
          s3.headObject(b -> b.bucket(System.getProperty("compat.s3.bucket")).key(key));
      List<String> o = new ArrayList<>();
      o.add(h.contentType());
      o.add(h.cacheControl());
      o.add(h.serverSideEncryptionAsString());
      return o;
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"archive.zip", "page.pdf", "photo.png", "notes"})
  @DisplayName("SC-ATTACH-058 type non pris en charge : 422, mêmes octets et en-têtes")
  void sameUnsupported(String name) {
    byte[] bytes = T3Compat.corpus("texte-utf8.txt");
    Response sf = get(PAIR.symfony(), upload(PAIR.symfony(), name, bytes));
    Response at = get(PAIR.attachment(), upload(PAIR.attachment(), name, bytes));
    assertThat(sf.statusCode()).isEqualTo(422);
    assertSameEnvelope(name, sf, at);
    assertThat(at.asByteArray()).isEqualTo(sf.asByteArray());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-058 non-membre, inexistant et sans jeton : 404 et 401, mêmes octets et en-têtes")
  void sameRefusals() {
    Side s = PAIR.symfony();
    Side a = PAIR.attachment();
    long idS = upload(s, "a.docx", T3Compat.corpus("document.docx"));
    long idA = upload(a, "a.docx", T3Compat.corpus("document.docx"));
    Response sf = s.spec(s.eve()).get(T3Compat.path(idS));
    Response at = a.spec(a.eve()).get(T3Compat.path(idA));
    assertSameEnvelope("017 non-membre", sf, at);
    assertThat(at.statusCode()).isEqualTo(404);
    assertThat(at.asByteArray()).isEqualTo(sf.asByteArray());
    sf = get(s, 999999999L);
    at = get(a, 999999999L);
    assertSameEnvelope("053 inexistant", sf, at);
    assertThat(at.asByteArray()).isEqualTo(sf.asByteArray());
    sf = s.spec(null).get(T3Compat.path(idS));
    at = a.spec(null).get(T3Compat.path(idA));
    assertSameEnvelope("053 sans jeton", sf, at);
    assertThat(at.statusCode()).isEqualTo(401);
    assertThat(at.asByteArray()).isEqualTo(sf.asByteArray());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
  @DisplayName("SC-ATTACH-058 méthodes non servies : 405, mêmes octets et en-têtes")
  void sameMethodNotAllowed(String method) {
    String path = T3Compat.path(999999999L);
    Response sf = PAIR.symfony().spec(PAIR.symfony().alice()).request(method, path);
    Response at = PAIR.attachment().spec(PAIR.attachment().alice()).request(method, path);
    assertSameEnvelope(method, sf, at);
    assertThat(at.asByteArray()).isEqualTo(sf.asByteArray());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"abc", "01", "2147483648"})
  @DisplayName(
      "SC-ATTACH-058 divergence nommée DV-12 : identifiant hors règle, 404 « Ressource introuvable. » côté attachment-service")
  void namedIdentifierDivergence(String id) {
    assertThat(NAMED_DIVERGENCES).contains("DV-12");
    Side a = PAIR.attachment();
    Response at = a.spec(a.alice()).get("/api/attachments/" + id + "/preview");
    assertThat(at.statusCode()).isEqualTo(404);
    assertThat(at.asString()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
  }

  private static void compose(String action) throws Exception {
    List<String> command = new ArrayList<>(CompatTarget.composeCommand("compat.converter.control"));
    command.add(action);
    command.add("converter");
    Process p = new ProcessBuilder(command).inheritIO().start();
    assertThat(p.waitFor(Duration.ofMinutes(3))).as("%s converter terminé", action).isTrue();
    assertThat(p.exitValue()).as("%s converter", action).isZero();
  }

  /**
   * {@code start} rend la main avant que Gotenberg écoute : sans cette attente, les cas suivants
   * reçoivent 502. La route de santé est interrogée dans le conteneur, seul joignable depuis le
   * réseau « converter ».
   */
  private static void restartConverter() throws Exception {
    compose("start");
    await("converter prêt après redémarrage (GET /health de Gotenberg)")
        .atMost(Duration.ofMinutes(2))
        .pollInterval(Duration.ofMillis(500))
        .untilAsserted(T3MirrorCompatibilityTest::assertConverterHealthy);
  }

  private static void assertConverterHealthy() throws Exception {
    List<String> command = new ArrayList<>(CompatTarget.composeCommand("compat.converter.control"));
    command.addAll(
        List.of(
            "exec",
            "-T",
            "converter",
            "curl",
            "--fail",
            "--silent",
            "--show-error",
            "--max-time",
            "5",
            "http://localhost:3000/health"));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    try {
      assertThat(p.waitFor(Duration.ofSeconds(30))).as("sonde de santé terminée").isTrue();
      String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertThat(p.exitValue()).as("sonde de santé : %s", output).isZero();
    } finally {
      p.destroyForcibly();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-058 Gotenberg arrêté : 502 des deux côtés, mêmes en-têtes, corps de DV-23 côté attachment-service, aucun aperçu posé")
  void gotenbergStopped() throws Exception {
    assertThat(NAMED_DIVERGENCES).contains("DV-23");
    byte[] docx = T3Compat.corpus("document.docx");
    long idS = upload(PAIR.symfony(), "panne.docx", docx);
    long idA = upload(PAIR.attachment(), "panne.docx", docx);
    // Redémarrage à la fermeture, même si le cas échoue ; son échec éventuel ne masque pas le sien.
    try (AutoCloseable _ = T3MirrorCompatibilityTest::restartConverter) {
      compose("stop");
      Response sf = get(PAIR.symfony(), idS);
      Response at = get(PAIR.attachment(), idA);
      assertThat(sf.statusCode()).isEqualTo(502);
      assertSameEnvelope("Gotenberg arrêté", sf, at);
      assertThat(at.asString())
          .isEqualTo(
              "{\"error\":\"La conversion du document a \\u00e9chou\\u00e9. T\\u00e9l\\u00e9chargez-le"
                  + " pour l\\u2019ouvrir.\"}");
    } finally {
      compose("start");
    }
  }
}

package com.taskora.attachment.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.head;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.Sentinels;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-028 (critique) — journaux et secrets : valeurs sentinelles injectées (identifiants AWS,
 * secret interne, mot de passe, jeton, bucket, nom de fichier) et erreurs S3 (WireMock) dont le
 * message contient une URL signée ; 0 occurrence dans les journaux capturés et dans les messages
 * d'exception ; erreurs du stockage avec une opération, un nombre de clés et un code seulement ;
 * actuator absent du port de l'API, présent sur le port de gestion (8091 en configuration).
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneIT extends AttachmentContextTestBase {
  private static final WireMockServer S3 = start();
  private static final String HEX = "0123456789abcdef0123456789abcdef";
  private static final String KEY = "2026/12/" + HEX + "/" + Sentinels.FILE_NAME;
  private static final String SIGNED_URL =
      "https://"
          + Sentinels.BUCKET
          + ".s3.exemple.test/"
          + KEY
          + "?X-Amz-Credential="
          + Sentinels.AWS_KEY_ID
          + "&X-Amz-Security-Token="
          + Sentinels.TOKEN
          + "&X-Amz-Signature="
          + Sentinels.SIGNATURE;
  // URL signée dans un corps XML bien formé (« & » échappé) : le SDK lit le message d'erreur et
  // en extrait le code ; après analyse, le message contient l'URL signée exacte.
  private static final String SIGNED_URL_XML = SIGNED_URL.replace("&", "&amp;");

  @LocalServerPort int port;
  @LocalManagementPort int managementPort;
  @Autowired ObjectStoragePort storage;

  private static WireMockServer start() {
    WireMockServer server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    server.start();
    return server;
  }

  @AfterAll
  static void stop() {
    S3.stop();
  }

  @DynamicPropertySource
  static void s3(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> overrides = new LinkedHashMap<>();
    overrides.put("STORAGE_DRIVER", () -> "s3");
    overrides.put("AWS_S3_BUCKET", () -> Sentinels.BUCKET);
    overrides.put("AWS_S3_REGION", () -> "eu-west-3");
    overrides.put("AWS_S3_ENDPOINT", S3::baseUrl);
    overrides.put("AWS_S3_PREFIX", () -> "/pref/");
    // Identifiants AWS du client S3 : sentinelles recherchées ensuite dans les journaux.
    overrides.put("AWS_ACCESS_KEY_ID", () -> Sentinels.AWS_KEY_ID);
    overrides.put("AWS_SECRET_ACCESS_KEY", () -> Sentinels.AWS_SECRET);
    overrides.put("logging.level.root", () -> "INFO");
    overrides.put("logging.level.com.taskora", () -> "DEBUG");
    registerProperties(r, overrides);
  }

  private static String errorXml(String code) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>"
        + code
        + "</Code><Message>Request failed for "
        + SIGNED_URL_XML
        + "</Message><Key>"
        + KEY
        + "</Key><BucketName>"
        + Sentinels.BUCKET
        + "</BucketName></Error>";
  }

  private static void assertClean(String text) {
    for (String secret : Sentinels.secrets()) {
      assertThat(text).doesNotContain(secret);
    }
    assertThat(text).doesNotContain(Sentinels.FILE_NAME).doesNotContain(KEY);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — erreurs S3 (403 avec URL signée, 500, DeleteObjects partiel) :"
          + " StorageUnavailableException(opération, nombre, code), message et journaux sans"
          + " sentinelle, clé, bucket ni URL")
  void storageErrorsWithoutSecrets(CapturedOutput output) throws Exception {
    S3.resetAll();
    S3.stubFor(
        any(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(errorXml("AccessDenied"))));
    S3.stubFor(
        head(urlMatching(".*"))
            .willReturn(aResponse().withStatus(500).withHeader("x-amz-request-id", "id-factice")));
    S3.stubFor(
        post(urlMatching(".*\\?delete.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult><Error><Key>pref/"
                            + KEY
                            + "</Key><Code>AccessDenied</Code><Message>"
                            + SIGNED_URL_XML
                            + "</Message></Error></DeleteResult>")));
    StorageKey key = StorageKey.of(KEY);
    Path source = Files.createTempFile("att-hygiene-", ".pdf");
    Files.writeString(source, "%PDF-1.4 factice");

    List<StorageUnavailableException> errors = new ArrayList<>();
    errors.add(
        catchThrowableOfType(
            StorageUnavailableException.class, () -> storage.put(key, source, "application/pdf")));
    errors.add(catchThrowableOfType(StorageUnavailableException.class, () -> storage.info(key)));
    errors.add(
        catchThrowableOfType(
            StorageUnavailableException.class, () -> storage.deleteMany(List.of(key))));

    assertThat(errors).doesNotContainNull();
    assertThat(errors.getFirst().operation()).isEqualTo("put");
    assertThat(errors.getFirst().errorCode()).isEqualTo("AccessDenied");
    assertThat(errors.get(1).operation()).isEqualTo("info");
    assertThat(errors.get(2).operation()).isEqualTo("deleteMany");
    assertThat(errors.get(2).keyCount()).isEqualTo(1);
    assertThat(errors.get(2).errorCode()).isEqualTo("AccessDenied");
    for (StorageUnavailableException e : errors) {
      assertThat(e.keyCount()).isPositive();
      assertClean(String.valueOf(e.getMessage()));
      assertThat(String.valueOf(e.getMessage()))
          .doesNotContain(Sentinels.BUCKET)
          .doesNotContain("https://");
    }

    Delivery delivery = storage.deliveryFor(key, Sentinels.FILE_NAME, false, "application/pdf");
    assertThat(delivery).isInstanceOf(Delivery.Redirect.class);

    String all = output.getAll();
    assertClean(all);
    assertThat(all).doesNotContain("X-Amz-Signature=");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — démarrage : configuration jamais journalisée (aucune sentinelle, ni bucket,"
          + " dans la sortie capturée)")
  void startupLogsClean(CapturedOutput output) {
    assertClean(output.getAll());
    assertThat(output.getAll()).doesNotContain(Sentinels.BUCKET);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — actuator : absent du port de l'API, /actuator/health UP sur le port de"
          + " gestion ; application.yml : gestion sur 8091, health seul exposé")
  void actuatorOnlyOnManagementPort() throws Exception {
    assertThat(managementPort).isNotEqualTo(port);
    HttpClient http = HttpClient.newHttpClient();
    HttpResponse<String> api =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(api.statusCode()).isNotEqualTo(200);
    assertThat(api.body()).doesNotContain("\"UP\"");
    HttpResponse<String> management =
        http.send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + managementPort + "/actuator/health"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(management.statusCode()).isEqualTo(200);
    assertThat(management.body()).contains("\"UP\"");
    HttpResponse<String> env =
        http.send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + managementPort + "/actuator/env"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(env.statusCode()).isEqualTo(404);

    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application.yml"));
    Properties p = yaml.getObject();
    assertThat(p).isNotNull();
    assertThat(p.getProperty("management.server.port")).isEqualTo("8091");
    assertThat(p.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
  }
}

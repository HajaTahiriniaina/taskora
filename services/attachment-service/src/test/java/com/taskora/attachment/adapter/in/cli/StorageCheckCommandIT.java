package com.taskora.attachment.adapter.in.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.attachment.support.ChildJvm;
import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-ATTACH-026 — {@code --attachment.storage-check} dans un processus Java séparé (classpath de
 * test, environnement vidé puis rempli des seules variables A-ATT-7) : sans serveur web, sans base
 * (URL de base injoignable), code 0 ou 1, sortie sans secret ni URL signée, objet de contrôle
 * supprimé. S3 : s3mock (A-ATT-9) ; pannes : WireMock 403 et point d'accès injoignable.
 */
class StorageCheckCommandIT {
  private static final String PREFIX = "pref/";
  private static final List<String> SYS =
      List.of("-Dserver.port=0", "-Dmanagement.server.port=0", "-Dlogging.level.root=INFO");
  private static WireMockServer wireMock;

  @TempDir Path local;

  @BeforeAll
  static void start() {
    S3Mock.bucket(Sentinels.BUCKET);
    wireMock = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    wireMock.start();
  }

  @AfterAll
  static void stop() {
    if (wireMock != null) {
      wireMock.stop();
    }
  }

  private Map<String, String> s3Env(String endpoint) {
    Map<String, String> env = Sentinels.baseEnv(local.toString());
    env.put("STORAGE_DRIVER", "s3");
    env.put("AWS_S3_BUCKET", Sentinels.BUCKET);
    env.put("AWS_S3_REGION", S3Mock.REGION);
    env.put("AWS_ACCESS_KEY_ID", Sentinels.AWS_KEY_ID);
    env.put("AWS_SECRET_ACCESS_KEY", Sentinels.AWS_SECRET);
    env.put("AWS_S3_ENDPOINT", endpoint);
    env.put("AWS_S3_PREFIX", "/" + PREFIX);
    return env;
  }

  private static void assertNoSecret(String output) {
    for (String secret : Sentinels.secrets()) {
      assertThat(output).as("sortie sans valeur secrète").doesNotContain(secret);
    }
    assertThat(output).doesNotContainPattern("X-Amz-Signature=[0-9a-f]");
    assertThat(output).doesNotContainPattern("X-Amz-Credential=[A-Za-z0-9]");
    assertThat(output).doesNotContain("Tomcat started").doesNotContain("Tomcat initialized");
    assertThat(output).doesNotContain("HikariPool").doesNotContain("Flyway");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — S3 joignable : code 0, lignes de app:storage:check, URL masquée, aucun objet"
          + " restant, ni serveur web ni base")
  void s3Nominal() {
    ChildJvm.Result r = ChildJvm.run(s3Env(S3Mock.endpoint()), SYS, 120, StorageCheckRunner.FLAG);
    assertThat(r.timedOut()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output())
        .contains("Stockage : s3://" + Sentinels.BUCKET + "/" + PREFIX)
        .contains("✔ écriture")
        .contains("✔ lecture")
        .contains("✔ URL de livraison : ")
        .contains("X-Amz-Signature=…")
        .contains("✔ suppression")
        .contains("Le stockage fonctionne.");
    assertNoSecret(r.output().replace("s3://" + Sentinels.BUCKET, "s3://<bucket>"));
    assertThat(S3Mock.keys(Sentinels.BUCKET, PREFIX + "0000/00/"))
        .as("objet de contrôle supprimé")
        .isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — S3 refusant l'écriture (WireMock 403 AccessDenied) : code 1, « Échec : »"
          + " sans secret, aucune suppression nécessaire")
  void s3WriteRefused() {
    wireMock.resetAll();
    wireMock.stubFor(
        any(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>AccessDenied</Code>"
                            + "<Message>Access Denied https://s3.exemple.test/?X-Amz-Signature="
                            + Sentinels.SIGNATURE
                            + "</Message></Error>")));
    ChildJvm.Result r = ChildJvm.run(s3Env(wireMock.baseUrl()), SYS, 120, StorageCheckRunner.FLAG);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output()).contains("Échec : ").doesNotContain("Le stockage fonctionne.");
    assertNoSecret(r.output());
    wireMock.verify(putRequestedFor(urlMatching("/" + Sentinels.BUCKET + "/pref/0000/00/.*")));
    wireMock.verify(0, deleteRequestedFor(anyUrl()));
  }

  @Test
  @DisplayName("SC-ATTACH-026 — S3 injoignable : code 1, « Échec : » sans secret ni URL")
  void s3Unreachable() {
    ChildJvm.Result r =
        ChildJvm.run(s3Env("http://127.0.0.1:9"), SYS, 180, StorageCheckRunner.FLAG);
    assertThat(r.timedOut()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output()).contains("Échec : ");
    assertNoSecret(r.output());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — pilote local : code 0, aucun fichier restant sous 0000/00, aucune base"
          + " touchée")
  void localNominal() throws IOException {
    ChildJvm.Result r =
        ChildJvm.run(Sentinels.baseEnv(local.toString()), SYS, 120, StorageCheckRunner.FLAG);
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(r.output()).contains("Stockage : local:").contains("Le stockage fonctionne.");
    assertNoSecret(r.output());
    Path dir = local.resolve("0000/00");
    if (Files.isDirectory(dir)) {
      try (Stream<Path> files = Files.list(dir)) {
        assertThat(files.toList()).as("objet de contrôle supprimé").isEmpty();
      }
    }
  }

  @Test
  @DisplayName("SC-ATTACH-026 — détection de l'option dans les arguments de main")
  void flagDetection() {
    assertThat(StorageCheckRunner.requested("--attachment.storage-check")).isTrue();
    assertThat(StorageCheckRunner.requested("--spring.profiles.active=x", StorageCheckRunner.FLAG))
        .isTrue();
    assertThat(StorageCheckRunner.requested()).isFalse();
    assertThat(StorageCheckRunner.requested("--server.port=8080")).isFalse();
  }
}

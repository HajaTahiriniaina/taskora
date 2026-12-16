package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-046 (R-ATT7) — aucune connexion JDBC tenue pendant un appel au stockage : pendant que
 * l'écriture de l'original est retardée côté S3 (WireMock), la base ne montre aucune transaction
 * ouverte du compte {@code attachment} ; de même pendant la suppression des objets, après
 * validation.
 */
class ConnectionNotHeldDuringStorageIT extends T2WebTestBase {
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().port(freePort()).bindAddress("127.0.0.1"));

  static {
    WIRE.start();
  }

  private static int freePort() {
    try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
      return s.getLocalPort();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(s3Driver(false));
    o.put("AWS_S3_ENDPOINT", WIRE::baseUrl);
    o.put("AWS_S3_BUCKET", () -> T1Data.BUCKET);
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  private static long openTransactions() {
    return AttachmentDatabase.count(
        "SELECT COUNT(*) FROM information_schema.INNODB_TRX t JOIN information_schema.PROCESSLIST p"
            + " ON p.ID = t.trx_mysql_thread_id WHERE p.USER = 'attachment'");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — pendant l'écriture (retardée) de l'original et pendant la suppression des objets, aucune"
          + " transaction du compte attachment n'est ouverte (aucune connexion tenue pendant le stockage)")
  void noTransactionDuringStorageCalls() {
    WIRE.stubFor(
        any(urlPathMatching("/" + T1Data.BUCKET + "/pfx/.*"))
            .willReturn(
                aResponse().withStatus(200).withHeader("ETag", "\"abc\"").withFixedDelay(3000)));
    CompletableFuture<Resp> upload =
        CompletableFuture.supplyAsync(() ->
            postFile(
                T2Data.ALICE,
                T2Data.CARD,
                "lent.pdf",
                "application/pdf",
                ascii("%PDF-1.4\n%%EOF\n")));
    await()
        .atMost(Duration.ofSeconds(20))
        .until(() -> !WIRE.getAllServeEvents().isEmpty() || upload.isDone());
    assertThat(upload.isDone()).as("l'écriture est en cours").isFalse();
    assertThat(openTransactions()).as("transactions ouvertes pendant put").isZero();
    assertThat(upload.join().status()).isEqualTo(201);

    WIRE.resetAll();
    WIRE.stubFor(
        any(urlPathMatching("/" + T1Data.BUCKET + ".*"))
            .willReturn(
                aResponse().withStatus(200).withBody("<DeleteResult/>").withFixedDelay(3000)));
    T2Data.attachmentBy(9960, T2Data.CARD, "a-supprimer.pdf", T1Data.key("d.pdf"), T2Data.ALICE);
    CompletableFuture<Resp> delete =
        CompletableFuture.supplyAsync(() -> deleteAs(T2Data.ALICE, 9960));
    await()
        .atMost(Duration.ofSeconds(20))
        .until(() -> !WIRE.getAllServeEvents().isEmpty() || delete.isDone());
    assertThat(delete.isDone()).as("la suppression des objets est en cours").isFalse();
    assertThat(openTransactions()).as("transactions ouvertes pendant deleteMany").isZero();
    assertThat(delete.join().status()).isEqualTo(204);
  }
}

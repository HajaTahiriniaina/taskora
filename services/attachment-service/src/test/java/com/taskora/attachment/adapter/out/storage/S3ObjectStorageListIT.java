package com.taskora.attachment.adapter.out.storage;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.StorageContainerMissingException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.port.out.StoredObject;
import com.taskora.attachment.application.service.ListStoredFilesService;
import com.taskora.attachment.support.S3Mock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * SC-ATTACH-070 — pilote S3 (s3mock) : pagination, préfixe de l'installation, et objets d'une autre
 * installation du même bucket jamais listés quand elle a son propre préfixe.
 */
class S3ObjectStorageListIT {
  private static final String BUCKET = "attachment-list-it";

  /** Plus d'une page (1 000 clés au plus par réponse). */
  private static final int MANY = 1_005;

  @BeforeAll
  static void objects() {
    S3Mock.bucket(BUCKET);
    try (S3Client s3 = S3Mock.client()) {
      IntStream.range(0, MANY).parallel().forEach(i -> put(s3, "mien/" + key(i)));
      put(s3, "mien-aussi/" + key(1));
      put(s3, "autre/" + key(2));
      put(s3, key(3));
      put(s3, "sauvegardes/taskora.sql.gz");
    }
  }

  private static void put(S3Client s3, String key) {
    s3.putObject(b -> b.bucket(BUCKET).key(key), RequestBody.fromString("x"));
  }

  private static String key(int n) {
    return "2026/12/" + String.format("%032x", n) + ".png";
  }

  private static S3StorageSettings settings(String bucket, String endpoint, String prefix) {
    return new S3StorageSettings(
        bucket,
        S3Mock.REGION,
        S3Mock.TEST_KEY_ID,
        S3Mock.TEST_SECRET,
        endpoint,
        prefix,
        null,
        Duration.ofSeconds(5),
        Duration.ofSeconds(20),
        Duration.ofSeconds(20));
  }

  private static List<StoredObject> list(String bucket, String prefix) {
    try (S3ObjectStorage storage =
        new S3ObjectStorage(settings(bucket, S3Mock.endpoint(), prefix), new IcuAsciiSlugger())) {
      List<StoredObject> found = new ArrayList<>();
      storage.list(found::add);
      return found;
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 S3 — 1 005 objets : toutes les pages lues, clés sans préfixe, date de l'objet")
  void allPages() {
    List<StoredObject> found = list(BUCKET, "/mien/");
    assertThat(found)
        .extracting(StoredObject::path)
        .containsExactlyInAnyOrderElementsOf(
            IntStream.range(0, MANY).mapToObj(S3ObjectStorageListIT::key).toList());
    assertThat(found)
        .allSatisfy(o ->
            assertThat(o.lastModified())
                .isBetween(Instant.now().minusSeconds(3600), Instant.now().plusSeconds(60)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 S3 — préfixe vide : tout le bucket est lu, mais KeyPattern écarte les fichiers rangés sous le préfixe d'une autre installation")
  void emptyPrefixNeverListsPrefixedInstallations() {
    try (S3ObjectStorage storage =
        new S3ObjectStorage(settings(BUCKET, S3Mock.endpoint(), ""), new IcuAsciiSlugger())) {
      List<String> lines = new ArrayList<>();
      Clock later = Clock.offset(Clock.systemUTC(), Duration.ofDays(8));
      ListStoredFilesService.Counts counts =
          new ListStoredFilesService(storage, later).list(lines::add);
      assertThat(lines).containsExactly(key(3));
      assertThat(counts).isEqualTo(new ListStoredFilesService.Counts(1, 0, MANY + 3));
    }
  }

  @Test
  @DisplayName("SC-ATTACH-070 S3 — bucket absent : erreur, jamais une liste vide")
  void missingBucket() {
    assertThatThrownBy(() -> list("attachment-list-absent", "mien"))
        .isInstanceOf(StorageContainerMissingException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 S3 — seconde page refusée : erreur avec le code AWS, jamais une fin normale")
  void secondPageFails() {
    WireMockServer wireMock = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    wireMock.start();
    try (S3ObjectStorage storage =
        new S3ObjectStorage(settings(BUCKET, wireMock.baseUrl(), "mien"), new IcuAsciiSlugger())) {
      wireMock.stubFor(
          any(anyUrl())
              .withQueryParam("continuation-token", absent())
              .willReturn(
                  xml(
                      200,
                      "<ListBucketResult><Name>b</Name><KeyCount>1</KeyCount>"
                          + "<IsTruncated>true</IsTruncated>"
                          + "<NextContinuationToken>suite</NextContinuationToken><Contents><Key>mien/"
                          + key(1)
                          + "</Key><LastModified>2026-06-01T00:00:00.000Z</LastModified>"
                          + "<Size>1</Size></Contents></ListBucketResult>")));
      wireMock.stubFor(
          any(anyUrl())
              .withQueryParam("continuation-token", equalTo("suite"))
              .willReturn(
                  xml(403, "<Error><Code>AccessDenied</Code><Message>m</Message></Error>")));
      List<StoredObject> found = new ArrayList<>();
      assertThatThrownBy(() -> storage.list(found::add))
          .isInstanceOfSatisfying(
              StorageUnavailableException.class,
              e -> assertThat(e.errorCode()).isEqualTo("AccessDenied"));
      assertThat(found).hasSize(1);
    } finally {
      wireMock.stop();
    }
  }

  private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder xml(
      int status, String body) {
    return aResponse()
        .withStatus(status)
        .withHeader("Content-Type", "application/xml")
        .withBody("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + body);
  }
}

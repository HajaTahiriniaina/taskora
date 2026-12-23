package com.taskora.attachment.adapter.out.storage;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.head;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.AttachmentAccessQueryPort;
import com.taskora.attachment.application.port.out.StorageContainerMissingException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.service.ReadAttachmentContentService;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccess;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.S3Mock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-061 — la sonde {@code GET Range: bytes=0-0} qui suit un {@code HEAD} 404 : une erreur
 * n'est jamais « absent ».
 */
class S3ObjectStorageProbeIT {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";
  private static final StorageKey KEY = StorageKey.of(DIR + "/secret-sonde.pdf");
  private static WireMockServer wire;

  private final MutableClock clock = new MutableClock();

  @BeforeAll
  static void start() {
    wire = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    wire.start();
  }

  @AfterAll
  static void stop() {
    wire.stop();
  }

  @BeforeEach
  void headIs404() {
    wire.resetAll();
    wire.stubFor(head(anyUrl()).willReturn(aResponse().withStatus(404)));
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-12-23T10:00:00Z");

    void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private S3ObjectStorage storage() {
    return new S3ObjectStorage(
        new S3StorageSettings(
            "compartiment-sonde",
            S3Mock.REGION,
            S3Mock.TEST_KEY_ID,
            S3Mock.TEST_SECRET,
            wire.baseUrl(),
            "pref/",
            null,
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2)),
        new IcuAsciiSlugger(),
        clock);
  }

  private static ResponseDefinitionBuilder s3Error(int status, String code) {
    return aResponse()
        .withStatus(status)
        .withHeader("Content-Type", "application/xml")
        .withBody("<Error><Code>" + code + "</Code><Message>m</Message></Error>");
  }

  private static void probe(ResponseDefinitionBuilder response) {
    wire.stubFor(get(anyUrl()).willReturn(response));
  }

  private static int probes() {
    return wire.findAll(getRequestedFor(anyUrl())).size();
  }

  private void assertInfoFails(ResponseDefinitionBuilder response) {
    probe(response);
    try (S3ObjectStorage s = storage()) {
      assertThatThrownBy(() -> s.info(KEY))
          .isInstanceOfSatisfying(
              StorageUnavailableException.class,
              e -> {
                assertThat(e.operation()).isEqualTo("info");
                assertThat(e.getMessage()).doesNotContain(DIR).doesNotContain("secret-sonde");
              });
    }
    assertThat(probes()).isPositive();
  }

  @ParameterizedTest(name = "sonde → {0}")
  @ValueSource(ints = {403, 500, 503})
  @DisplayName("SC-ATTACH-061 sonde en 403, 500 ou 503 → erreur de info, jamais « absent »")
  void probeErrorStatus(int status) {
    assertInfoFails(s3Error(status, status == 403 ? "AccessDenied" : "InternalError"));
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde coupée → erreur de info")
  void probeReset() {
    assertInfoFails(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde hors délai → erreur de info")
  void probeTimeout() {
    assertInfoFails(aResponse().withStatus(404).withFixedDelay(5_000));
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde en 404 sans corps → « absent » (garde-fou)")
  void probeBare404() {
    probe(aResponse().withStatus(404));
    try (S3ObjectStorage s = storage()) {
      assertThat(s.info(KEY)).isEmpty();
    }
    assertThat(probes()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde en échec : rien n'est mémorisé comme sain (garde-fou)")
  void failedProbeIsNotMemorised() {
    probe(s3Error(403, "AccessDenied"));
    try (S3ObjectStorage s = storage()) {
      try {
        s.info(KEY);
      } catch (StorageUnavailableException expected) {
        // Seul l'appel suivant est vérifié ici ; l'erreur l'est par probeErrorStatus.
      }
      probe(s3Error(404, "NoSuchBucket"));
      assertThatThrownBy(() -> s.info(KEY)).isInstanceOf(StorageContainerMissingException.class);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-061 compartiment sain mémorisé 30 s exactement (garde-fou)")
  void healthyBucketExpiresAfterThirtySeconds() {
    probe(s3Error(404, "NoSuchKey"));
    try (S3ObjectStorage s = storage()) {
      assertThat(s.info(KEY)).isEmpty();
      probe(s3Error(404, "NoSuchBucket"));

      clock.advance(Duration.ofSeconds(30).minusNanos(1));
      assertThat(s.info(KEY)).isEmpty();
      assertThat(probes()).isEqualTo(1);

      clock.advance(Duration.ofNanos(1));
      assertThatThrownBy(() -> s.info(KEY)).isInstanceOf(StorageContainerMissingException.class);
      assertThat(probes()).isEqualTo(2);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-061 HEAD /content, compartiment absent → introuvable (garde-fou)")
  void headContentKeeps404WhenBucketIsMissing() {
    probe(s3Error(404, "NoSuchBucket"));
    AttachmentAccessQueryPort access = mock(AttachmentAccessQueryPort.class);
    when(access.findForAccess(anyLong(), anyInt()))
        .thenReturn(
            Optional.of(
                new AttachmentAccess(1, KEY.value(), 10, false, false, false, false, "member")));
    try (S3ObjectStorage s = storage()) {
      ReadAttachmentContentService service = new ReadAttachmentContentService(access, s);
      assertThatThrownBy(() -> service.read(1, 1, true))
          .isInstanceOf(ResourceNotFoundException.class);
    }
  }
}

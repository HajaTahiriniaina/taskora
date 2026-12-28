package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ObjectStream;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort.Candidate;
import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A-ATT-27 point 3, « original lent » (décision de Paul du 28/12/2026) : un budget épuisé après le
 * téléchargement laisse un essai de décodage sans aucune attente ; épuisé avant, rien n'est
 * téléchargé. Le budget est court et la lenteur est simulée par le stockage factice.
 */
class EnsureThumbnailLateDownloadTest {
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef/a.png";

  /** Marge du budget : l'en-tête en mémoire se lit bien avant, même sur une machine chargée. */
  private static final Duration BUDGET = Duration.ofSeconds(1);

  /** Plus long que le budget entier : celui-ci est épuisé à coup sûr au retour de l'appel. */
  private static final Duration LATENCY = BUDGET.plusMillis(100);

  private final List<String> events = new ArrayList<>();
  private final List<Duration> decoderWaits = new ArrayList<>();
  private final SlowStorage storage = new SlowStorage();

  /** Générateur factice : note l'attente demandée et n'écrit aucune miniature. */
  private final ThumbnailGeneratorPort generator =
      new ThumbnailGeneratorPort() {
        @Override
        public Optional<Path> generate(Path source, ThumbnailPlan plan) {
          events.add("generate sans borne d'attente");
          return Optional.empty();
        }

        @Override
        public Optional<Path> generate(Path source, ThumbnailPlan plan, Duration attenteMax) {
          events.add("generate");
          decoderWaits.add(attenteMax);
          return Optional.empty();
        }
      };

  /** Une seule place : un second appel ne passe que si la première a été rendue. */
  private EnsureThumbnailService service() {
    ThumbnailCandidateQueryPort candidates = mock(ThumbnailCandidateQueryPort.class);
    when(candidates.findForThumbnail(1))
        .thenReturn(Optional.of(new Candidate(KEY, "image/png", null)));
    FileIngestion ingestion =
        new FileIngestion(
            mock(ContentTypeDetectorPort.class),
            storage,
            generator,
            mock(RandomHexPort.class),
            mock(Slugger.class),
            () -> YearMonth.of(2026, 12));
    return new EnsureThumbnailService(
        candidates,
        mock(ThumbnailKeyWritePort.class),
        storage,
        ingestion,
        mock(UnitOfWorkPort.class),
        1,
        BUDGET);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 budget épuisé après le téléchargement : générateur appelé avec une"
          + " attente exactement nulle, null et place rendue s'il ne produit rien")
  void decodesWithoutAnyWaitWhenTheDownloadExhaustedTheBudget() {
    storage.slowDownload = true;
    EnsureThumbnailService service = service();

    assertThat(service.ensure(1)).isEmpty();
    assertThat(service.ensure(1)).isEmpty();

    // Duration.ZERO : ni négative, ni le reste du budget, ni les 30 s des envois. Le générateur
    // suit directement le téléchargement, sans autre accès au stockage, et rien n'est écrit.
    assertThat(events)
        .containsExactly(
            "read", "abort", "download", "generate", "read", "abort", "download", "generate");
    assertThat(decoderWaits).containsExactly(Duration.ZERO, Duration.ZERO);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 témoin : budget épuisé pendant la lecture d'en-tête, null sans"
          + " téléchargement ni décodage")
  void neitherDownloadsNorDecodesWhenTheHeaderReadExhaustedTheBudget() {
    storage.slowRead = true;

    assertThat(service().ensure(1)).isEmpty();

    assertThat(events).containsExactly("read", "abort");
    assertThat(decoderWaits).isEmpty();
  }

  /** Latence simulée : le temps est l'objet du test. */
  private static void delay() {
    try {
      new CountDownLatch(1).await(LATENCY.toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** PNG 1200 × 900 : un plan de miniature existe. */
  private static byte[] png() {
    try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      ImageIO.write(new BufferedImage(1200, 900, BufferedImage.TYPE_INT_RGB), "png", out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Stockage factice : un seul PNG, lectures lentes à la demande, journal des appels. */
  private final class SlowStorage implements ObjectStoragePort {
    private final byte[] object = png();
    private boolean slowRead;
    private boolean slowDownload;

    @Override
    public ObjectStream read(StorageKey key) {
      events.add("read");
      if (slowRead) {
        delay();
      }
      InputStream body = new ByteArrayInputStream(object);
      return new ObjectStream() {
        @Override
        public InputStream body() {
          return body;
        }

        @Override
        public long size() {
          return object.length;
        }

        @Override
        public void abort() {
          events.add("abort");
        }

        @Override
        public void close() {
          events.add("close");
        }
      };
    }

    @Override
    public void download(StorageKey key, Path target) {
      events.add("download");
      if (slowDownload) {
        delay();
      }
      try {
        Files.write(target, object);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    @Override
    public InputStream openStream(StorageKey key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void put(StorageKey key, Path source, String contentType) {
      events.add("put");
    }

    @Override
    public boolean exists(StorageKey key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<ObjectInfo> info(StorageKey key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void delete(StorageKey key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void deleteMany(Collection<StorageKey> keys) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Delivery deliveryFor(
        StorageKey key, String filename, boolean inline, String contentType) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String describe() {
      return "test";
    }
  }
}

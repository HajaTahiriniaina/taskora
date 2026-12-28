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
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A-ATT-27 point 2 (mineur 2 de T4) : l'en-tête est lu en flux puis abandonné, jamais vidangé (en
 * S3 un {@code close} peut lire tout l'objet).
 */
class EnsureThumbnailHeaderReadTest {
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef/a.png";
  private static final long OBJECT_SIZE = 100L * 1024 * 1024;

  private final RecordingStorage storage = new RecordingStorage();

  /** PNG de 10 000 × 7 000 pixels annoncés, suivi de zéros jusqu'à 100 Mio. */
  private static byte[] header() {
    ByteBuffer b = ByteBuffer.allocate(33);
    b.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
    b.putInt(13).put(new byte[] {'I', 'H', 'D', 'R'}).putInt(10_000).putInt(7_000);
    b.put((byte) 8).put((byte) 2);
    return b.array();
  }

  private EnsureThumbnailService service() {
    ThumbnailCandidateQueryPort candidates = mock(ThumbnailCandidateQueryPort.class);
    when(candidates.findForThumbnail(1))
        .thenReturn(Optional.of(new Candidate(KEY, "image/png", null)));
    FileIngestion ingestion =
        new FileIngestion(
            mock(ContentTypeDetectorPort.class),
            storage,
            mock(ThumbnailGeneratorPort.class),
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
        Duration.ofSeconds(3));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 A-ATT-27 gros objet sans miniature possible : quelques octets lus, abort avant"
          + " toute fermeture, aucune copie")
  void readsOnlyTheHeaderThenAborts() {
    assertThat(service().ensure(1)).isEmpty();

    assertThat(storage.events).startsWith("read", "abort").doesNotContain("download", "put");
    assertThat(storage.bytesRead).isLessThanOrEqualTo(64L * 1024);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 lecture d'en-tête en erreur : null, flux abandonné, place rendue")
  void abortsAndReleasesTheSlotWhenTheHeaderReadFails() {
    storage.failure = true;
    EnsureThumbnailService service = service();

    assertThat(service.ensure(1)).isEmpty();
    assertThat(service.ensure(1)).isEmpty();

    assertThat(storage.events).containsSubsequence("read", "abort", "read", "abort");
    assertThat(storage.events).startsWith("read", "abort").doesNotContain("download", "put");
  }

  /** Stockage factice : un seul gros objet, et le journal des appels. */
  private static final class RecordingStorage implements ObjectStoragePort {
    private final List<String> events = new ArrayList<>();
    private long bytesRead;
    private boolean failure;

    @Override
    public ObjectStream read(StorageKey key) {
      events.add("read");
      InputStream body = new Body();
      return new ObjectStream() {
        @Override
        public InputStream body() {
          return body;
        }

        @Override
        public long size() {
          return OBJECT_SIZE;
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

    private final class Body extends InputStream {
      private final byte[] head = header();
      private long position;

      @Override
      public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
      }

      @Override
      public int read(byte[] target, int offset, int length) throws IOException {
        if (failure) {
          throw new IOException("panne de test");
        }
        if (position >= OBJECT_SIZE) {
          return -1;
        }
        int n = (int) Math.min(length, OBJECT_SIZE - position);
        for (int i = 0; i < n; i++, position++) {
          target[offset + i] = position < head.length ? head[(int) position] : 0;
        }
        bytesRead += n;
        return n;
      }

      @Override
      public void close() {
        events.add("close");
      }
    }

    @Override
    public void download(StorageKey key, Path target) {
      events.add("download");
    }

    @Override
    public InputStream openStream(StorageKey key) {
      events.add("openStream");
      return new Body();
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

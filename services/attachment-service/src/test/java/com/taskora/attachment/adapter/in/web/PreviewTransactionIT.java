package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import com.taskora.attachment.application.port.out.ConversionFailedException;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Converter;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3Storage;
import com.taskora.attachment.support.T3WebTestBase;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-056 (R-ATT7) — aucune connexion JDBC tenue pendant la lecture de l'original, la
 * conversion et l'écriture du PDF ; original jamais chargé en mémoire ; fichiers temporaires
 * supprimés sur tous les chemins.
 */
@Import({T3Converter.class, T3Storage.class})
class PreviewTransactionIT extends T3WebTestBase {
  private static final byte[] DOCX = T3Data.corpus("document.docx");

  @Autowired private DataSource dataSource;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private int activeConnections() {
    try {
      return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 aucune connexion JDBC active pendant la lecture de l'original, la conversion ni l'écriture du PDF")
  void noConnectionHeld() {
    Doc doc = T3Data.doc(storage().store(), "connexions.docx", DOCX);
    Map<String, Integer> active = new ConcurrentHashMap<>();
    T3Storage.probe(method -> active.merge(method, activeConnections(), Math::max));
    T3Converter.probe(() -> active.merge("convert", activeConnections(), Math::max));
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(active).containsKeys("convert", "put");
    assertThat(active.keySet()).containsAnyOf(T3Storage.READS);
    assertThat(active.values()).as("connexions actives %s", active).containsOnly(0);
  }

  @Test
  @DisplayName("SC-ATTACH-056 fichiers temporaires supprimés après un succès")
  void temporaryFilesAfterSuccess() {
    Doc doc = T3Data.doc(storage().store(), "succes.docx", DOCX);
    Set<String> before = T3Data.temporaryFiles();
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(T3Data.temporaryFiles()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-ATTACH-056 fichiers temporaires supprimés après ConversionFailedException (502)")
  void temporaryFilesAfterConversionFailure() {
    Doc doc = T3Data.doc(storage().store(), "echec.docx", DOCX);
    Set<String> before = T3Data.temporaryFiles();
    T3Converter.failWith(new ConversionFailedException("test", null));
    assertJsonError(preview(T2Data.ALICE, doc.id()), 502, T3Data.CONVERSION_FAILED);
    assertThat(T3Data.temporaryFiles()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 erreur inattendue pendant la conversion : 500, fichiers temporaires supprimés, place rendue")
  void unexpectedError() {
    Set<String> before = T3Data.temporaryFiles();
    for (int i = 0; i < 3; i++) {
      Doc doc = T3Data.doc(storage().store(), "imprevu.docx", DOCX);
      T3Converter.failWith(new IllegalStateException("panne inattendue de test"));
      assertJsonError(preview(T2Data.ALICE, doc.id()), 500, T3Data.INTERNAL);
      assertThat(T3Data.previewKey(doc.id())).isNull();
    }
    assertThat(T3Data.temporaryFiles()).isEqualTo(before);
    T3Converter.failWith(null);
    Doc doc = T3Data.doc(storage().store(), "apres.docx", DOCX);
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-056 original de 100 Mio jamais chargé en mémoire : moins de 32 Mio alloués par le fil de la requête")
  void originalIsNotLoadedInMemory() throws IOException {
    Path big = Files.createTempFile("att-t3-volume-", ".bin");
    try {
      byte[] chunk = T1Data.pattern(1 << 20);
      try (OutputStream out = Files.newOutputStream(big)) {
        for (int i = 0; i < 100; i++) {
          out.write(chunk);
        }
      }
      String key = T1Data.key("volume.docx");
      T1Data.local().putFile(key, big);
      Doc doc = T3Data.row(T2Data.CARD, "volume.docx", key, null);
      ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
      AtomicLong start = new AtomicLong(-1);
      AtomicLong end = new AtomicLong(-1);
      T3Converter.withoutCapture();
      T3Storage.probe(method -> {
        long now = threads.getCurrentThreadAllocatedBytes();
        start.compareAndSet(-1, now);
        end.set(now);
      });
      assertConverted(preview(T2Data.ALICE, doc.id()), doc);
      assertThat(T3Converter.calls()).hasSize(1);
      assertThat(T3Converter.calls().getFirst().size()).isEqualTo(100L << 20);
      assertThat(start.get()).isNotNegative();
      assertThat(end.get() - start.get()).isBetween(1L, 32L << 20);
    } finally {
      Files.deleteIfExists(big);
    }
  }
}

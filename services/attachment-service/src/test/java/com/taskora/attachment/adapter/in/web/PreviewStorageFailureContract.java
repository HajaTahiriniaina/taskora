package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T3Converter;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3Storage;
import com.taskora.attachment.support.T3WebTestBase;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;

/**
 * SC-ATTACH-056 — original absent, clé hors motif (DV-24), pannes du stockage et mise à jour de
 * {@code preview_key} en échec. Rejoué avec le pilote local et l'émulateur S3 ({@code NoSuchKey}
 * réel).
 */
@Import({T3Converter.class, T3Storage.class})
@ExtendWith(OutputCaptureExtension.class)
abstract class PreviewStorageFailureContract extends T3WebTestBase {
  private static final byte[] DOCX = T3Data.corpus("document.docx");

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private Doc fresh() {
    return T3Data.doc(storage().store(), "stock.docx", DOCX);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 original absent du stockage : 404 « Ressource introuvable. » (DV-24), aucun appel à Gotenberg")
  void originalMissing() {
    Doc doc = T3Data.row(T2Data.CARD, "absent.docx", T1Data.key("absent.docx"), null);
    Set<String> keys = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    assertJsonError(preview(T2Data.ALICE, doc.id()), 404, T3Data.NOT_FOUND);
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T3Data.previewKey(doc.id())).isNull();
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"../x.docx", "legacy/x.docx", "/etc/x.docx", "2026/12/court/x.docx"})
  @DisplayName(
      "SC-ATTACH-056 storage_key hors KeyPattern : 404 (DV-24), aucune lecture du stockage, aucun appel à Gotenberg")
  void keyOutsidePattern(String key) {
    Doc doc = T3Data.row(T2Data.CARD, "piege.docx", key, null);
    T1Instrumentation.reset();
    assertJsonError(preview(T2Data.ALICE, doc.id()), 404, T3Data.NOT_FOUND);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T3Data.previewKey(doc.id())).isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 stockage indisponible à la lecture : 500, aucun appel à Gotenberg, puis succès")
  void readFailure() {
    Doc doc = fresh();
    Set<String> tmp = T3Data.temporaryFiles();
    T3Storage.failing(T3Storage.READS);
    assertJsonError(preview(T2Data.ALICE, doc.id()), 500, T3Data.INTERNAL);
    assertThat(T3Converter.calls()).isEmpty();
    assertThat(T3Data.previewKey(doc.id())).isNull();
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
    T3Storage.reset();
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 stockage indisponible à l'écriture du PDF : 500, preview_key inchangée, fichiers temporaires supprimés")
  void writeFailure() {
    Doc doc = fresh();
    Set<String> keys = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    T3Storage.failing("put");
    assertJsonError(preview(T2Data.ALICE, doc.id()), 500, T3Data.INTERNAL);
    assertThat(T3Converter.calls()).hasSize(1);
    assertThat(T3Data.previewKey(doc.id())).isNull();
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
    T3Storage.reset();
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-056 mise à jour de preview_key en échec : 500, preview_key inchangée, PDF orphelin journalisé en WARN sans clé ni nom")
  void updateFailure(CapturedOutput output) {
    Doc doc = fresh();
    Set<String> before = storage().keys();
    int offset = output.getAll().length();
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER att_t3_fail BEFORE UPDATE ON taskora.attachment FOR EACH ROW SIGNAL"
                + " SQLSTATE '45000' SET MESSAGE_TEXT = 'echec-t3-mise-a-jour'"));
    try {
      assertJsonError(preview(T2Data.ALICE, doc.id()), 500, T3Data.INTERNAL);
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t3_fail"));
    }
    assertThat(T3Converter.calls()).hasSize(1);
    assertThat(T3Data.previewKey(doc.id())).isNull();
    String logs = output.getAll().substring(offset);
    assertThat(logs.lines()).anyMatch(l -> l.matches(".*\\bWARN\\b.*"));
    assertThat(logs)
        .doesNotContain("apercu.pdf")
        .doesNotContain("stock.docx")
        .doesNotContain(doc.key());
    Set<String> orphans = new TreeSet<>(storage().keys());
    orphans.removeAll(before);
    for (String orphan : orphans) {
      assertThat(orphan).matches(T3Data.KEY_REGEX);
      assertThat(logs).doesNotContain(orphan.substring(8, 40));
    }
  }
}

package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.PhpOracle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SC-ATTACH-061 et 063 — pilote local : types affinés par l'extension, suppression complète. */
class LocalObjectStorageT4Test {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";

  @TempDir Path root;
  private LocalObjectStorage storage;

  @BeforeEach
  void create() {
    storage = new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  private StorageKey put(String name, byte[] content) throws IOException {
    Files.createDirectories(root.resolve(DIR));
    Files.write(root.resolve(DIR).resolve(name), content);
    return StorageKey.of(DIR + "/" + name);
  }

  private void assertType(String name, byte[] content, String type) throws IOException {
    assertThat(storage.info(put(name, content)))
        .as(name)
        .contains(new ObjectInfo(content.length, type));
  }

  private static byte[] corpus(String name) throws IOException {
    return Files.readAllBytes(PhpOracle.corpus(name));
  }

  @Test
  @DisplayName("SC-ATTACH-061 info : .docx, .xlsx, .odt, .doc ont leur type officiel (DV-7)")
  void refinedTypes() throws IOException {
    assertType(
        "a.docx",
        corpus("document.docx"),
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    assertType(
        "a.xlsx",
        corpus("classeur.xlsx"),
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    assertType("a.odt", corpus("texte.odt"), "application/vnd.oasis.opendocument.text");
    byte[] ole =
        Arrays.copyOf(
            new byte[] {
              (byte) 0xD0,
              (byte) 0xCF,
              0x11,
              (byte) 0xE0,
              (byte) 0xA1,
              (byte) 0xB1,
              0x1A,
              (byte) 0xE1
            },
            2048);
    assertType("a.doc", ole, "application/msword");
  }

  @Test
  @DisplayName("SC-ATTACH-061 info : jamais d'affinage d'une image ou d'un PDF d'après le nom")
  void noRefinementTowardsDisplayableTypes() throws IOException {
    assertThat(storage.info(put("faux.pdf", new byte[] {0, 1, 2, 3})).orElseThrow().type())
        .isEqualTo("application/octet-stream");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 deleteMany : toutes les clés sont essayées malgré un échec, puis erreur sans chemin (DV-30)")
  void deleteManyTriesEveryKey() throws IOException {
    StorageKey first = put("un.txt", new byte[] {1});
    StorageKey last = put("trois.txt", new byte[] {3});
    Files.createDirectories(root.resolve(DIR).resolve("bloque"));
    Files.writeString(root.resolve(DIR).resolve("bloque").resolve("x"), "x");
    StorageKey blocked = StorageKey.of(DIR + "/bloque");

    assertThatThrownBy(() -> storage.deleteMany(List.of(first, blocked, last)))
        .isInstanceOfSatisfying(
            StorageUnavailableException.class,
            e -> assertThat(e.getMessage()).doesNotContain(root.toString()).doesNotContain(DIR));
    assertThat(storage.exists(first)).isFalse();
    assertThat(storage.exists(last)).isFalse();
  }
}

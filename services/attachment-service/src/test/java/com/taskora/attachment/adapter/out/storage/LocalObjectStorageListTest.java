package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.StorageContainerMissingException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.port.out.StoredObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SC-ATTACH-070 — pilote local : liste des fichiers ordinaires sous la racine, avec leur date. */
class LocalObjectStorageListTest {
  private static final String HEX = "0123456789abcdef0123456789abcdef";
  private static final Instant DATE = Instant.parse("2026-06-01T10:00:00Z");

  @TempDir Path tmp;

  private static LocalObjectStorage storage(Path root) {
    return new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  private static List<StoredObject> list(Path root) {
    List<StoredObject> found = new ArrayList<>();
    storage(root).list(found::add);
    return found;
  }

  private static Path write(Path root, String key) throws IOException {
    Path file = root.resolve(key);
    Files.createDirectories(file.getParent());
    Files.writeString(file, "x");
    return Files.setLastModifiedTime(file, FileTime.from(DATE));
  }

  @Test
  @DisplayName("SC-ATTACH-070 local — clés relatives et date du fichier, deux formes de clé")
  void keysAndDates() throws IOException {
    write(tmp, "2026/06/" + HEX + ".png");
    write(tmp, "2026/07/" + HEX + "/devis.pdf");
    assertThat(list(tmp))
        .containsExactlyInAnyOrder(
            new StoredObject("2026/06/" + HEX + ".png", DATE),
            new StoredObject("2026/07/" + HEX + "/devis.pdf", DATE));
  }

  @Test
  @DisplayName("SC-ATTACH-070 local — liens symboliques (fichier, dossier) jamais suivis ni listés")
  void symlinksIgnored() throws IOException {
    Path outside = Files.createDirectory(tmp.resolve("ailleurs"));
    Path target = write(outside, HEX + "/a.pdf");
    Path root = Files.createDirectory(tmp.resolve("racine"));
    write(root, "2026/06/" + HEX + ".png");
    Files.createSymbolicLink(root.resolve("2026/06/lien.png"), target);
    Files.createSymbolicLink(root.resolve("2026/07"), outside);
    assertThat(list(root)).containsExactly(new StoredObject("2026/06/" + HEX + ".png", DATE));
  }

  @Test
  @DisplayName("SC-ATTACH-070 local — racine elle-même lien symbolique : contenu listé")
  void symlinkedRoot() throws IOException {
    Path real = Files.createDirectory(tmp.resolve("reelle"));
    write(real, "2026/06/" + HEX + ".png");
    assertThat(list(Files.createSymbolicLink(tmp.resolve("lien"), real))).hasSize(1);
  }

  @Test
  @DisplayName("SC-ATTACH-070 local — racine absente : erreur, jamais une liste vide")
  void missingRoot() {
    assertThatThrownBy(() -> list(tmp.resolve("absente")))
        .isInstanceOf(StorageContainerMissingException.class)
        .hasMessageNotContaining("absente");
  }

  @Test
  @DisplayName("SC-ATTACH-070 local — dossier illisible : erreur, jamais une liste incomplète")
  void unreadableDirectory() throws IOException {
    assumeThat(System.getProperty("user.name")).isNotEqualTo("root");
    write(tmp, "2026/06/" + HEX + ".png");
    Path dir = tmp.resolve("2026/06");
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("---------"));
    try {
      assertThatThrownBy(() -> list(tmp))
          .isInstanceOf(StorageUnavailableException.class)
          .hasMessageNotContaining("2026/06");
    } finally {
      Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
    }
  }
}

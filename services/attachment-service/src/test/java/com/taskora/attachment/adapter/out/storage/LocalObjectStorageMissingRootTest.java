package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SC-ATTACH-061 — pilote local : une racine absente est une erreur, jamais « absent ». */
class LocalObjectStorageMissingRootTest {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";
  private static final StorageKey KEY = StorageKey.of(DIR + "/absent.pdf");

  @TempDir Path tmp;

  private static LocalObjectStorage storage(Path root) {
    return new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  private void assertInfoUnavailable(Path root) {
    assertThatThrownBy(() -> storage(root).info(KEY))
        .isInstanceOfSatisfying(
            StorageUnavailableException.class,
            e -> {
              assertThat(e.operation()).isEqualTo("info");
              assertThat(e.getMessage())
                  .doesNotContain(tmp.getFileName().toString())
                  .doesNotContain(DIR);
            });
  }

  @Test
  @DisplayName("SC-ATTACH-061 local : racine inexistante → StorageUnavailableException")
  void missingRoot() {
    assertInfoUnavailable(tmp.resolve("racine-absente"));
  }

  @Test
  @DisplayName("SC-ATTACH-061 local : racine disparue après la création de l'adaptateur")
  void rootRemovedAfterwards() throws IOException {
    Path root = Files.createDirectory(tmp.resolve("racine"));
    LocalObjectStorage storage = storage(root);
    assertThat(storage.info(KEY)).isEmpty();
    Files.delete(root);
    assertThatThrownBy(() -> storage.info(KEY)).isInstanceOf(StorageUnavailableException.class);
  }

  @Test
  @DisplayName("SC-ATTACH-061 local : racine qui n'est pas un dossier → erreur")
  void rootIsAFile() throws IOException {
    assertInfoUnavailable(Files.writeString(tmp.resolve("racine-fichier"), "x"));
  }

  @Test
  @DisplayName("SC-ATTACH-061 local : racine saine, même vide, clé absente → vide (garde-fou)")
  void absentKeyInHealthyRoot() throws IOException {
    LocalObjectStorage storage = storage(tmp);
    assertThat(storage.info(KEY)).isEmpty();
    Files.createDirectories(tmp.resolve(DIR));
    assertThat(storage.info(KEY)).isEmpty();
  }
}

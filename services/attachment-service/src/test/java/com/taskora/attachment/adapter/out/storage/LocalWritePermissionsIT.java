package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-051 (retour arrière, volet permissions) — fichiers écrits par attachment-service dans
 * le volume local lisibles par {@code api} sans dépendre de l'uid : fichiers {@code rw-r--r--}
 * (0644), dossiers {@code AAAA}, {@code AAAA/MM}, {@code AAAA/MM/<hex>} lisibles et traversables
 * par les autres ({@code r-x}), jamais écrits par les autres. Originaux, miniatures et fichiers du
 * texte riche.
 */
class LocalWritePermissionsIT extends T2WebTestBase {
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

  private void assertReadableByOthers(String key) throws IOException {
    Path file = storage().localPath(key);
    Set<PosixFilePermission> f = Files.getPosixFilePermissions(file);
    assertThat(f)
        .contains(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.GROUP_READ,
            PosixFilePermission.OTHERS_READ)
        .doesNotContain(
            PosixFilePermission.OTHERS_WRITE,
            PosixFilePermission.OTHERS_EXECUTE,
            PosixFilePermission.GROUP_EXECUTE);
    Path dir = file.getParent();
    for (int i = 0; i < 3; i++) {
      Set<PosixFilePermission> d = Files.getPosixFilePermissions(dir);
      assertThat(d)
          .as("dossier %s", dir.getFileName())
          .contains(
              PosixFilePermission.OWNER_READ,
              PosixFilePermission.OWNER_WRITE,
              PosixFilePermission.OWNER_EXECUTE,
              PosixFilePermission.GROUP_READ,
              PosixFilePermission.GROUP_EXECUTE,
              PosixFilePermission.OTHERS_READ,
              PosixFilePermission.OTHERS_EXECUTE)
          .doesNotContain(PosixFilePermission.OTHERS_WRITE);
      dir = dir.getParent();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — original, miniature et fichier du texte riche écrits en local : fichiers 0644, dossiers 0755 lisibles"
          + " par les autres (uid de api compris)")
  void writtenFilesAreReadableByApi() throws IOException {
    Resp card =
        postFile(
            T2Data.ALICE, T2Data.CARD, "grande.png", "image/png", T2Images.noisePng(1000, 800));
    assertThat(card.status()).isEqualTo(201);
    assertThat(card.json().get("thumbUrl").isNull()).isFalse();
    assertReadableByOthers(keyOf(card.json().get("url").asString()));
    assertReadableByOthers(keyOf(card.json().get("thumbUrl").asString()));
    Resp rich = postUpload(T2Data.ALICE, "texte.txt", "text/plain", ascii("texte"));
    assertThat(rich.status()).isEqualTo(201);
    assertReadableByOthers(keyOf(rich.json().get("url").asString()));
  }
}

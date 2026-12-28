package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A-ATT-27 point 1 (mineur 4 de T4, DV-9) — pilote local : {@code download} et {@code openStream}
 * ne suivent pas un lien qui sort de la racine.
 */
class LocalObjectStorageSymlinkTest {
  private static final String HEX = "0123456789abcdef0123456789abcdef";
  private static final String DIR = "2026/12/" + HEX;
  private static final String OUTSIDE = "hors-racine";
  private static final String INSIDE = "sous-racine";

  @TempDir Path base;
  private Path root;
  private Path outside;
  private LocalObjectStorage storage;

  @BeforeEach
  void create() throws IOException {
    root = Files.createDirectory(base.resolve("racine"));
    outside = Files.createDirectory(base.resolve("dehors"));
    Files.writeString(outside.resolve("a.txt"), OUTSIDE);
    storage = new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  private Path directory() throws IOException {
    return Files.createDirectories(root.resolve(DIR));
  }

  private static StorageKey key(String name) {
    return StorageKey.of(DIR + "/" + name);
  }

  private void assertDownloadRefused(StorageKey key) throws IOException {
    Path target = Files.writeString(base.resolve("cible"), "inchangé");
    assertThatThrownBy(() -> storage.download(key, target))
        .isInstanceOf(ObjectNotFoundException.class);
    assertThat(target).hasContent("inchangé");
  }

  private void assertStreamRefused(StorageKey key) {
    assertThatThrownBy(
            () -> {
              try (InputStream in = storage.openStream(key)) {
                in.readAllBytes();
              }
            })
        .isInstanceOf(ObjectNotFoundException.class);
  }

  private void assertServed(StorageKey key, String content) throws IOException {
    Path target = base.resolve("copie");
    storage.download(key, target);
    assertThat(target).hasContent(content);
    try (InputStream in = storage.openStream(key)) {
      assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(content);
    }
  }

  private StorageKey fileLinkOutside() throws IOException {
    Files.createSymbolicLink(directory().resolve("a.txt"), outside.resolve("a.txt"));
    return key("a.txt");
  }

  private StorageKey directoryLinkOutside() throws IOException {
    Files.createDirectories(root.resolve("2026/12"));
    Files.createSymbolicLink(root.resolve(DIR), outside);
    return key("a.txt");
  }

  @Test
  @DisplayName("A-ATT-27 download : fichier lié hors de la racine = objet absent, cible intacte")
  void downloadRefusesAFileLinkedOutside() throws IOException {
    assertDownloadRefused(fileLinkOutside());
  }

  @Test
  @DisplayName("A-ATT-27 openStream : fichier lié hors de la racine = objet absent")
  void openStreamRefusesAFileLinkedOutside() throws IOException {
    assertStreamRefused(fileLinkOutside());
  }

  @Test
  @DisplayName("A-ATT-27 download : dossier lié hors de la racine = objet absent, cible intacte")
  void downloadRefusesADirectoryLinkedOutside() throws IOException {
    assertDownloadRefused(directoryLinkOutside());
  }

  @Test
  @DisplayName("A-ATT-27 openStream : dossier lié hors de la racine = objet absent")
  void openStreamRefusesADirectoryLinkedOutside() throws IOException {
    assertStreamRefused(directoryLinkOutside());
  }

  @Test
  @DisplayName("A-ATT-27 témoin : lien restant sous la racine et fichier ordinaire servis")
  void insideTheRootIsServed() throws IOException {
    Files.writeString(directory().resolve("ordinaire.txt"), INSIDE);
    Files.createSymbolicLink(directory().resolve("lien.txt"), directory().resolve("ordinaire.txt"));
    assertServed(key("ordinaire.txt"), INSIDE);
    assertServed(key("lien.txt"), INSIDE);
  }

  @Test
  @DisplayName("A-ATT-27 témoin : racine elle-même atteinte par un lien, objet servi")
  void linkedRootIsServed() throws IOException {
    Files.writeString(directory().resolve("ordinaire.txt"), INSIDE);
    Path link = Files.createSymbolicLink(base.resolve("racine-liee"), root);
    storage = new LocalObjectStorage(link, new TikaContentTypeDetector(), new IcuAsciiSlugger());
    assertServed(key("ordinaire.txt"), INSIDE);
  }

  @Test
  @DisplayName("A-ATT-27 témoin : objet absent = ObjectNotFoundException")
  void missingObject() throws IOException {
    assertDownloadRefused(key("absent.txt"));
    assertStreamRefused(key("absent.txt"));
  }
}

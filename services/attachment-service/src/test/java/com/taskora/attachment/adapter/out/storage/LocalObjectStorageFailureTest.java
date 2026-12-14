package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStream;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

/**
 * SC-ATTACH-024 (critique) — {@link LocalObjectStorage} : lecture en flux, liens symboliques hors
 * racine et pannes du système de fichiers (opération et code, jamais de chemin).
 */
class LocalObjectStorageFailureTest {
  private static final String DIR = "2026/12/0123456789abcdef0123456789abcdef";

  @TempDir Path root;
  @TempDir Path outside;
  private LocalObjectStorage storage;

  @BeforeEach
  void create() {
    storage = new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  private static StorageKey key(String name) {
    return StorageKey.of(DIR + "/" + name);
  }

  private Path file(String name, String content) throws IOException {
    Files.createDirectories(root.resolve(DIR));
    return Files.writeString(root.resolve(DIR).resolve(name), content);
  }

  private void assertUnavailable(ThrowingCallable call, String operation) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            StorageUnavailableException.class,
            e -> {
              assertThat(e.operation()).isEqualTo(operation);
              assertThat(e.keyCount()).isEqualTo(1);
              assertThat(e.getMessage()).doesNotContain(root.toString()).doesNotContain(DIR);
            });
  }

  @Test
  @DisplayName("SC-ATTACH-024 — read : taille et contenu ; abort ferme le flux sans erreur")
  void readStream() throws IOException {
    file("a.txt", "contenu");
    try (ObjectStream stream = storage.read(key("a.txt"))) {
      assertThat(stream.size()).isEqualTo(7);
      assertThat(new String(stream.body().readAllBytes(), StandardCharsets.UTF_8))
          .isEqualTo("contenu");
    }
    ObjectStream aborted = storage.read(key("a.txt"));
    aborted.abort();
    assertThatThrownBy(() -> aborted.body().read()).isInstanceOf(IOException.class);
    assertThatThrownBy(() -> storage.read(key("absent.txt")))
        .isInstanceOf(ObjectNotFoundException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — lien symbolique hors racine, boucle de liens ou dossier : objet introuvable")
  void unsafeOrIrregularPaths() throws IOException {
    Files.createDirectories(root.resolve(DIR));
    Path secret = Files.writeString(outside.resolve("secret.txt"), "hors racine");
    Files.createSymbolicLink(root.resolve(DIR).resolve("lien.txt"), secret);
    Path loop = root.resolve(DIR).resolve("boucle.txt");
    Files.createSymbolicLink(loop, loop);
    Files.createDirectory(root.resolve(DIR).resolve("dossier"));
    for (String name : new String[] {"lien.txt", "boucle.txt", "dossier"}) {
      assertThat(storage.info(key(name))).as(name).isEmpty();
      assertThatThrownBy(() -> storage.read(key(name)))
          .as(name)
          .isInstanceOf(ObjectNotFoundException.class);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — parent qui est un fichier : info vide, openStream indisponible")
  void parentIsAFile() throws IOException {
    Files.createDirectories(root.resolve("2026/12"));
    Files.writeString(root.resolve(DIR), "pas un dossier");
    assertThat(storage.info(key("a.txt"))).isEmpty();
    assertUnavailable(() -> storage.openStream(key("a.txt")), "openStream");
  }

  @Test
  @DisplayName("SC-ATTACH-024 — put impossible (dossier non créable ou source absente) : put")
  void putFailure() throws IOException {
    assertUnavailable(
        () -> storage.put(key("a.txt"), outside.resolve("absente"), "text/plain"), "put");
    Path rootFile = Files.writeString(outside.resolve("fichier"), "x");
    LocalObjectStorage broken =
        new LocalObjectStorage(rootFile, new TikaContentTypeDetector(), new IcuAsciiSlugger());
    assertUnavailable(() -> broken.put(key("a.txt"), rootFile, "text/plain"), "put");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — delete d'un dossier non vide et download sur une cible non vide : opération"
          + " signalée indisponible")
  void deleteAndDownloadFailures() throws IOException {
    file("a.txt", "x");
    StorageKey occupied = key("dossier");
    Files.createDirectory(root.resolve(occupied.value()));
    Files.writeString(root.resolve(occupied.value()).resolve("enfant"), "x");
    assertUnavailable(() -> storage.delete(occupied), "delete");
    Files.writeString(outside.resolve("present"), "x");
    assertUnavailable(() -> storage.download(key("a.txt"), outside), "download");
  }

  @Test
  @DisplayName("SC-ATTACH-024 — accès refusé après résolution : indisponible, pas « introuvable »")
  void accessDenied() throws IOException {
    // Simulé : chmod ne refuse rien au compte root, le test dépendrait du compte d'exécution.
    Path real = file("a.txt", "x").toRealPath();
    try (MockedStatic<Files> files = mockStatic(Files.class, CALLS_REAL_METHODS)) {
      files.when(() -> Files.size(real)).thenThrow(new AccessDeniedException(real.toString()));
      assertUnavailable(() -> storage.read(key("a.txt")), "read");
      assertUnavailable(() -> storage.info(key("a.txt")), "info");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — résolution du chemin en échec : read indisponible, pas « introuvable »")
  void pathResolutionFailure() {
    // Nom au-delà de NAME_MAX : refusé par le système de fichiers quel que soit le compte.
    LocalObjectStorage broken =
        new LocalObjectStorage(
            outside.resolve("n".repeat(300)), new TikaContentTypeDetector(), new IcuAsciiSlugger());
    assertUnavailable(() -> broken.read(key("a.txt")), "read");
    assertUnavailable(() -> broken.info(key("a.txt")), "read");
  }
}

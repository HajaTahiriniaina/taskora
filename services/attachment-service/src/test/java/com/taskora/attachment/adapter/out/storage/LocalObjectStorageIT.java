package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.domain.model.AsciiFallback;
import com.taskora.attachment.domain.model.ContentDisposition;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.PhpOracle;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-ATTACH-024 (critique) — {@link LocalObjectStorage} ({@code ATTACHMENT_LOCAL_DIR}) : chemins
 * {@code <racine>/<clé>}, dossiers créés, absent → introuvable, type par le détecteur (équivalent
 * de {@code mime_content_type}), diffusion {@code LocalFile} en {@code private, max-age=2592000}.
 */
class LocalObjectStorageIT {
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @TempDir Path root;
  @TempDir Path tmp;
  private LocalObjectStorage storage;

  @BeforeEach
  void create() {
    storage = new LocalObjectStorage(root, new TikaContentTypeDetector(), new IcuAsciiSlugger());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — put : fichier <racine>/<clé>, dossiers AAAA/MM/<hex> créés, contenu copié ;"
          + " remplacement d'un objet existant")
  void putCreatesDirectories() throws IOException {
    StorageKey key = StorageKey.of("2026/12/" + HEX + "/Rapport-final.pdf");
    Path src = PhpOracle.corpus("pdf-minimal.pdf");
    storage.put(key, src, "application/pdf");
    Path stored = root.resolve("2026/12/" + HEX + "/Rapport-final.pdf");
    assertThat(stored).hasSameBinaryContentAs(src);
    Path other = Files.writeString(tmp.resolve("autre.txt"), "remplacé");
    storage.put(key, other, "text/plain");
    assertThat(stored).hasContent("remplacé");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — info : taille et type détecté sur le contenu ; exists ; download ;"
          + " openStream")
  void readBack() throws IOException {
    StorageKey key = StorageKey.of("2026/12/" + HEX + ".png");
    Path src = PhpOracle.corpus("png.png");
    storage.put(key, src, "image/png");
    assertThat(storage.info(key)).contains(new ObjectInfo(Files.size(src), "image/png"));
    assertThat(storage.exists(key)).isTrue();
    Path target = tmp.resolve("copie.png");
    storage.download(key, target);
    assertThat(target).hasSameBinaryContentAs(src);
    try (InputStream in = storage.openStream(key)) {
      assertThat(in.readAllBytes()).isEqualTo(Files.readAllBytes(src));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — absent : info vide, exists faux, delete sans erreur, download, openStream et"
          + " deliveryFor → ObjectNotFoundException")
  void absent() {
    StorageKey key = StorageKey.of("2026/12/" + HEX + "/absent.pdf");
    assertThat(storage.info(key)).isEmpty();
    assertThat(storage.exists(key)).isFalse();
    storage.delete(key);
    storage.deleteMany(List.of(key));
    assertThatThrownBy(() -> storage.download(key, tmp.resolve("x")))
        .isInstanceOf(ObjectNotFoundException.class);
    assertThatThrownBy(() -> storage.openStream(key)).isInstanceOf(ObjectNotFoundException.class);
    assertThatThrownBy(() -> storage.deliveryFor(key, "absent.pdf", true, "application/pdf"))
        .isInstanceOf(ObjectNotFoundException.class);
  }

  @Test
  @DisplayName("SC-ATTACH-024 — delete et deleteMany (clés présentes, absentes, en double)")
  void deletes() throws IOException {
    Path src = Files.writeString(tmp.resolve("x.txt"), "x");
    StorageKey a = StorageKey.of("2026/12/" + HEX + "/a.txt");
    StorageKey b = StorageKey.of("2026/12/" + HEX + "/b.txt");
    StorageKey c = StorageKey.of("2026/12/" + HEX + "/c.txt");
    storage.put(a, src, "text/plain");
    storage.put(b, src, "text/plain");
    storage.delete(a);
    assertThat(storage.exists(a)).isFalse();
    storage.deleteMany(List.of(b, c, b));
    assertThat(storage.exists(b)).isFalse();
    storage.deleteMany(List.of());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — diffusion : LocalFile(chemin, type, Content-Disposition de Symfony, private,"
          + " max-age=2592000)")
  void localFileDelivery() throws IOException {
    StorageKey key = StorageKey.of("2026/12/" + HEX + "/Echeancier-ete.pdf");
    storage.put(key, PhpOracle.corpus("pdf-minimal.pdf"), "application/pdf");
    String name = "Échéancier été.pdf";
    Delivery d = storage.deliveryFor(key, name, true, "application/pdf");
    assertThat(d)
        .isEqualTo(
            new Delivery.LocalFile(
                root.resolve(key.value()),
                "application/pdf",
                ContentDisposition.make(
                    "inline", name, AsciiFallback.of(name, new IcuAsciiSlugger())),
                "private, max-age=2592000"));
    Delivery a = storage.deliveryFor(key, "page.html", false, "application/octet-stream");
    assertThat(((Delivery.LocalFile) a).contentDisposition()).startsWith("attachment; ");
    assertThat(((Delivery.LocalFile) a).contentType()).isEqualTo("application/octet-stream");
  }

  @Test
  @DisplayName("SC-ATTACH-024 — fichier de 0 octet : écrit, info de taille 0")
  void emptyFile() throws IOException {
    StorageKey key = StorageKey.of("2026/12/" + HEX + "/vide.bin");
    storage.put(key, PhpOracle.corpus("vide.bin"), "application/x-empty");
    assertThat(storage.info(key)).isPresent();
    assertThat(storage.info(key).get().size()).isZero();
  }

  @Test
  @DisplayName("SC-ATTACH-024 — describe : local:<racine>")
  void describe() {
    assertThat(storage.describe()).isEqualTo("local:" + root);
  }
}

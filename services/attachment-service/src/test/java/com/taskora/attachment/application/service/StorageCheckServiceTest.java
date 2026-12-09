package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-ATTACH-026 — contrôle du stockage ({@code app:storage:check}), en Java pur sur un port simulé
 * : écriture, relecture, URL de diffusion masquée, suppression ; code 0 ou 1 ; objet {@code
 * 0000/00/<32 hex>.png} supprimé dans tous les cas où il a été écrit (DV-4).
 */
class StorageCheckServiceTest {
  private static final String HEX = "abcdef0123456789abcdef0123456789";
  private static final String KEY = "0000/00/" + HEX + ".png";
  private static final String SIGNATURE = "c0ffee" + "0".repeat(58);
  private static final String CREDENTIAL =
      "AKIAFACTICE000000000%2F20261208%2Feu-west-3%2Fs3%2Faws4_request";
  private static final String TOKEN = "jeton-factice-de-session";

  @TempDir Path work;

  /** Stockage simulé, en mémoire, avec pannes programmables. */
  static final class FakeStorage implements ObjectStoragePort {
    final Map<String, byte[]> objects = new LinkedHashMap<>();
    final List<String> calls = new ArrayList<>();
    String failOn = "";
    long reportedSize = -1;

    private void maybeFail(String op) {
      calls.add(op);
      if (failOn.equals(op)) {
        throw new StorageUnavailableException(op, 1, "AccessDenied", null);
      }
    }

    @Override
    public void put(StorageKey key, Path source, String contentType) {
      maybeFail("put");
      try {
        objects.put(key.value(), Files.readAllBytes(source));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    @Override
    public boolean exists(StorageKey key) {
      maybeFail("exists");
      return objects.containsKey(key.value());
    }

    @Override
    public Optional<ObjectInfo> info(StorageKey key) {
      maybeFail("info");
      byte[] b = objects.get(key.value());
      return b == null
          ? Optional.empty()
          : Optional.of(new ObjectInfo(reportedSize >= 0 ? reportedSize : b.length, "image/png"));
    }

    @Override
    public void delete(StorageKey key) {
      maybeFail("delete");
      objects.remove(key.value());
    }

    @Override
    public void deleteMany(Collection<StorageKey> keys) {
      maybeFail("deleteMany");
      keys.forEach(k -> objects.remove(k.value()));
    }

    @Override
    public void download(StorageKey key, Path target) {
      maybeFail("download");
      throw new ObjectNotFoundException();
    }

    @Override
    public InputStream openStream(StorageKey key) {
      maybeFail("openStream");
      byte[] b = objects.get(key.value());
      if (b == null) {
        throw new ObjectNotFoundException();
      }
      return new ByteArrayInputStream(b);
    }

    @Override
    public Delivery deliveryFor(
        StorageKey key, String filename, boolean inline, String contentType) {
      maybeFail("deliveryFor");
      return new Delivery.Redirect(
          302,
          URI.create(
              "https://s3.exemple.test/bucket-factice/"
                  + key.value()
                  + "?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential="
                  + CREDENTIAL
                  + "&X-Amz-Security-Token="
                  + TOKEN
                  + "&X-Amz-Signature="
                  + SIGNATURE),
          "private, max-age=600");
    }

    @Override
    public String describe() {
      return "s3://bucket-factice/pref/";
    }
  }

  private static List<String> run(FakeStorage storage, Path work, int[] code) {
    List<String> out = new ArrayList<>();
    code[0] = new StorageCheckService(storage, () -> HEX).run(work, out::add);
    return out;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — cas normal : Stockage, écriture, lecture, URL masquée, suppression, « Le"
          + " stockage fonctionne. », code 0, aucun objet restant")
  void nominal() {
    FakeStorage storage = new FakeStorage();
    int[] code = new int[1];
    List<String> out = run(storage, work, code);
    assertThat(code[0]).isZero();
    assertThat(out.getFirst()).isEqualTo("Stockage : s3://bucket-factice/pref/");
    assertThat(out).contains("✔ écriture", "✔ lecture", "✔ suppression");
    assertThat(out).anyMatch(l -> l.startsWith("✔ URL de livraison : https://s3.exemple.test/"));
    assertThat(out.getLast()).isEqualTo("Le stockage fonctionne.");
    assertThat(String.join("\n", out))
        .doesNotContain(SIGNATURE)
        .doesNotContain(CREDENTIAL)
        .doesNotContain(TOKEN)
        .contains("X-Amz-Signature=…");
    assertThat(storage.calls).startsWith("put").contains("info", "deliveryFor", "delete");
    assertThat(storage.objects).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — objet de contrôle : 0000/00/<32 hex>.png, PNG valide (signature PNG), taille"
          + " > 0")
  void controlObject() {
    FakeStorage storage = new FakeStorage();
    storage.failOn = "delete";
    int[] code = new int[1];
    run(storage, work, code);
    assertThat(storage.objects).containsOnlyKeys(KEY);
    byte[] png = storage.objects.get(KEY);
    assertThat(png.length).isPositive();
    assertThat(png)
        .as("PNG 1 × 1 de StorageCheckCommand")
        .isEqualTo(
            java.util.Base64.getDecoder()
                .decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — écriture refusée : « Échec : … » sans secret, code 1, aucune autre opération")
  void writeRefused() {
    FakeStorage storage = new FakeStorage();
    storage.failOn = "put";
    int[] code = new int[1];
    List<String> out = run(storage, work, code);
    assertThat(code[0]).isEqualTo(1);
    assertThat(out.getLast()).startsWith("Échec : ");
    assertThat(out).doesNotContain("✔ écriture");
    assertThat(storage.objects).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — panne après l'écriture (existence, lecture, URL) : code 1 et objet supprimé quand même"
          + " (DV-4)")
  void failureAfterWriteStillDeletes() {
    for (String op : List.of("exists", "info", "deliveryFor")) {
      FakeStorage storage = new FakeStorage();
      storage.failOn = op;
      int[] code = new int[1];
      List<String> out = run(storage, work, code);
      assertThat(code[0]).as(op).isEqualTo(1);
      assertThat(out.getLast()).as(op).startsWith("Échec : ");
      assertThat(storage.calls).as(op).contains("delete");
      assertThat(storage.objects).as("objet restant après une panne de %s", op).isEmpty();
    }
  }

  @Test
  @DisplayName("SC-ATTACH-026 — relecture de taille nulle : échec, code 1, objet supprimé")
  void emptyReadBack() {
    FakeStorage storage = new FakeStorage();
    storage.reportedSize = 0;
    int[] code = new int[1];
    List<String> out = run(storage, work, code);
    assertThat(code[0]).isEqualTo(1);
    assertThat(out.getLast()).startsWith("Échec : ");
    assertThat(storage.objects).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — masquage : X-Amz-Signature, X-Amz-Credential et X-Amz-Security-Token"
          + " remplacés par …, autres paramètres et URL sans signature inchangés")
  void maskSignedUrl() {
    String url =
        "https://h.exemple.test/b/k.png?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential="
            + CREDENTIAL
            + "&X-Amz-Date=20261208T120000Z&X-Amz-Expires=3600&X-Amz-SignedHeaders=host"
            + "&X-Amz-Security-Token="
            + TOKEN
            + "&X-Amz-Signature="
            + SIGNATURE;
    assertThat(StorageCheckService.maskSignedUrl(url))
        .isEqualTo(
            "https://h.exemple.test/b/k.png?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=…"
                + "&X-Amz-Date=20261208T120000Z&X-Amz-Expires=3600&X-Amz-SignedHeaders=host"
                + "&X-Amz-Security-Token=…&X-Amz-Signature=…");
    assertThat(StorageCheckService.maskSignedUrl("/srv/uploads/0000/00/" + HEX + ".png"))
        .isEqualTo("/srv/uploads/0000/00/" + HEX + ".png");
  }
}

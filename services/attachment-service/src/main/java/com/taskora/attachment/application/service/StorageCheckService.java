package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.io.Serial;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Contrôle du stockage ({@code --attachment.storage-check}, A-ATT-7) : mêmes étapes et mêmes
 * sorties qu'{@code app:storage:check} ; objet {@code 0000/00/<hex>.png} supprimé dans tous les cas
 * où il a été écrit ; signature, identifiant et jeton masqués (DV-4).
 */
public final class StorageCheckService {
  /** PNG 1 × 1 de {@code StorageCheckCommand}. */
  private static final String PNG_BASE64 =
      "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8"
          + "AAAAASUVORK5CYII=";

  private static final Pattern SECRET_PARAMS =
      Pattern.compile("(X-Amz-(?:Signature|Credential|Security-Token)=)[^&]+");

  private static final String GENERIC_FAILURE = "erreur inattendue du stockage.";

  private final ObjectStoragePort storage;
  private final RandomHexPort random;

  /**
   * Crée le service.
   *
   * @param storage stockage contrôlé
   * @param random partie aléatoire de la clé de contrôle
   */
  public StorageCheckService(ObjectStoragePort storage, RandomHexPort random) {
    this.storage = storage;
    this.random = random;
  }

  /**
   * Exécute le contrôle.
   *
   * @param workDir dossier temporaire (fichier PNG 1 × 1 de contrôle)
   * @param out sortie, ligne par ligne
   * @return code de sortie : 0 si le stockage fonctionne, 1 sinon
   */
  public int run(Path workDir, Consumer<String> out) {
    out.accept("Stockage : " + storage.describe());
    StorageKey key = StorageKey.of("0000/00/" + random.next() + ".png");
    boolean written = false;
    try {
      upload(workDir, key);
      written = true;
      out.accept("✔ écriture");
      require(storage.exists(key), "objet introuvable après écriture.");
      long size = storage.info(key).map(ObjectInfo::size).orElse(0L);
      require(size > 0, "taille de l’objet illisible.");
      out.accept("✔ lecture");
      Delivery delivery = storage.deliveryFor(key, "check.png", true, "image/png");
      if (delivery instanceof Delivery.Redirect redirect) {
        out.accept("✔ URL de livraison : " + maskSignedUrl(redirect.location().toString()));
      }
      storage.delete(key);
      written = false;
      out.accept("✔ suppression");
      out.accept("Le stockage fonctionne.");
      return 0;
    } catch (CheckFailure | StorageUnavailableException e) {
      return fail(key, written, String.valueOf(e.getMessage()), out);
    } catch (IOException | RuntimeException e) {
      return fail(key, written, GENERIC_FAILURE, out);
    }
  }

  /** Écrit le PNG de contrôle dans un fichier temporaire, l'envoie, puis supprime le fichier. */
  private void upload(Path workDir, StorageKey key) throws IOException {
    Path source = Files.createTempFile(workDir, "storage-check-", ".png");
    try {
      Files.write(source, Base64.getDecoder().decode(PNG_BASE64));
      storage.put(key, source, "image/png");
    } finally {
      Files.deleteIfExists(source);
    }
  }

  private static void require(boolean condition, String failure) {
    if (!condition) {
      throw new CheckFailure(failure);
    }
  }

  private int fail(StorageKey key, boolean written, String message, Consumer<String> out) {
    if (written) {
      try {
        storage.delete(key);
      } catch (RuntimeException ignored) {
        // Le message d'échec initial prime ; l'objet de contrôle reste au pire orphelin.
      }
    }
    out.accept("Échec : " + message);
    return 1;
  }

  /**
   * Masque {@code X-Amz-Signature}, {@code X-Amz-Credential} et {@code X-Amz-Security-Token} par
   * {@code …}.
   *
   * @param url URL de diffusion
   * @return URL affichable
   */
  public static String maskSignedUrl(String url) {
    return SECRET_PARAMS.matcher(url).replaceAll("$1…");
  }

  /** Échec d'une étape du contrôle, au message sûr. */
  private static final class CheckFailure extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;

    CheckFailure(String message) {
      super(message, null, false, false);
    }
  }
}

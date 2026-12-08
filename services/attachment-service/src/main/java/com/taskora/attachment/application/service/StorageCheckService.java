package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Contrôle du stockage ({@code --attachment.storage-check}, A-ATT-7) : mêmes étapes et mêmes
 * sorties qu'{@code app:storage:check} ; objet {@code 0000/00/<hex>.png} supprimé dans tous les cas
 * où il a été écrit ; signature, identifiant et jeton masqués (DV-4).
 */
public final class StorageCheckService {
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
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Masque {@code X-Amz-Signature}, {@code X-Amz-Credential} et {@code X-Amz-Security-Token} par
   * {@code …}.
   *
   * @param url URL de diffusion
   * @return URL affichable
   */
  public static String maskSignedUrl(String url) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

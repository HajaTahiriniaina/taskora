package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.StorageKey;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Stockage des objets (A-ATT-2 point 1), à clés typées. « Absent » n'est pas « erreur » : toute
 * erreur autre qu'un objet absent lève {@link StorageUnavailableException}.
 */
public interface ObjectStoragePort {
  /**
   * Écrit (ou remplace) l'objet.
   *
   * @param key clé
   * @param source fichier local
   * @param contentType type détecté
   */
  void put(StorageKey key, Path source, String contentType);

  /**
   * Existence (2xx vrai, 404 faux, toute autre erreur : exception, DV-3).
   *
   * @param key clé
   * @return vrai si l'objet existe
   */
  boolean exists(StorageKey key);

  /**
   * Taille et type.
   *
   * @param key clé
   * @return informations, ou vide si l'objet est absent
   * @throws StorageContainerMissingException si le compartiment ou la racine est absent
   */
  Optional<ObjectInfo> info(StorageKey key);

  /**
   * Supprime l'objet (absent = succès).
   *
   * @param key clé
   */
  void delete(StorageKey key);

  /**
   * Supprime des objets (dédoublonnés, lots de 1 000, absents ignorés).
   *
   * @param keys clés
   */
  void deleteMany(Collection<StorageKey> keys);

  /**
   * Copie l'objet dans un fichier local.
   *
   * @param key clé
   * @param target fichier cible
   */
  void download(StorageKey key, Path target);

  /**
   * Flux de l'objet, jamais chargé en mémoire.
   *
   * @param key clé
   * @return flux à fermer par l'appelant
   */
  InputStream openStream(StorageKey key);

  /**
   * Flux de l'objet pour {@code /api/attachments/{id}/content} (A-ATT-14 point 4) : {@code
   * ObjectNotFoundException} si absent, {@code StorageUnavailableException} sinon. Méthode par
   * défaut pour ne pas casser la doublure du port écrite en T0 (test intouchable) ; BackCodeur la
   * surcharge dans les deux adaptateurs.
   *
   * @param key clé
   * @return flux à fermer par l'appelant
   */
  default ObjectStream read(StorageKey key) {
    throw new UnsupportedOperationException("T1 : ObjectStoragePort.read");
  }

  /**
   * Parcourt tous les objets de cette installation, sans rien écrire (SC-ATTACH-070). Un parcours
   * incomplet lève une exception, jamais une fin normale. Méthode par défaut pour les doublures du
   * port, comme {@link #read}.
   *
   * @param consumer reçoit chaque objet, conforme ou non au motif des clés
   * @throws StorageContainerMissingException si le compartiment ou la racine est absent
   */
  default void list(Consumer<StoredObject> consumer) {
    throw new UnsupportedOperationException("ObjectStoragePort.list");
  }

  /**
   * Diffusion (AF18) : redirection S3 sans contrôle d'existence, ou fichier local.
   *
   * @param key clé
   * @param filename nom de téléchargement
   * @param inline affichage dans le navigateur
   * @param contentType type forcé
   * @return diffusion
   */
  Delivery deliveryFor(StorageKey key, String filename, boolean inline, String contentType);

  /**
   * Cible lisible, sans secret : {@code s3://<bucket>/<préfixe>} ou {@code local:<racine>}.
   *
   * @return description
   */
  String describe();
}

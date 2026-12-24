package com.taskora.imports.application.port.out;

import java.io.OutputStream;
import java.nio.file.Path;

/** Fichier temporaire d'un téléchargement. */
public interface TemporaryFilePort {
  /**
   * Crée un fichier vide.
   *
   * @return fichier, supprimé à sa fermeture
   */
  TemporaryFile create();

  /** Fichier temporaire. */
  interface TemporaryFile extends AutoCloseable {
    /**
     * Emplacement.
     *
     * @return chemin
     */
    Path path();

    /**
     * Flux d'écriture, à fermer par l'appelant.
     *
     * @return flux
     */
    OutputStream sink();

    @Override
    void close();
  }
}

package com.taskora.imports.application.port.in;

import com.taskora.imports.domain.file.PassResult;

/** Une passe de transfert. */
public interface TransferFilesUseCase {
  /**
   * Copie les fichiers en attente pendant la durée d'une passe.
   *
   * @param boardId tableau
   * @param key clé Trello, gardée le temps de la requête
   * @param token jeton Trello, gardé le temps de la requête
   * @return ce qui a été fait
   */
  PassResult transfer(long boardId, String key, String token);
}

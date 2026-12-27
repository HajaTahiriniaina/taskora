package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.file.LeftFile;
import java.time.Duration;
import java.util.List;

/** Ajout en liens, par board-service, des fichiers laissés sur Trello (I-ADR-16). */
public interface BoardAbandonPort {
  /**
   * Envoie une page, une seule fois.
   *
   * @param boardId tableau
   * @param files 1 à 500 fichiers, triés par carte
   * @param timeout durée totale de l'appel
   * @return faux si board-service n'a pas répondu à temps
   * @throws IllegalStateException tout autre échec
   */
  boolean add(long boardId, List<LeftFile> files, Duration timeout);
}

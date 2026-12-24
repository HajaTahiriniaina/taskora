package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.file.AttachmentResult;
import com.taskora.imports.domain.file.QueuedFile;
import java.nio.file.Path;
import java.time.Duration;

/** Copie d'un fichier chez attachment-service, idempotente par fichier. */
public interface AttachmentImportPort {
  /**
   * Envoie le fichier en flux.
   *
   * @param file ligne de la file
   * @param content fichier téléchargé
   * @param timeout délai total de l'envoi
   * @return résultat typé, jamais d'exception pour un échec attendu
   */
  AttachmentResult send(QueuedFile file, Path content, Duration timeout);
}

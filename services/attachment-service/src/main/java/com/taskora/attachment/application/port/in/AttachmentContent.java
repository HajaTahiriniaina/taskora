package com.taskora.attachment.application.port.in;

import com.taskora.attachment.application.port.out.ObjectStream;
import java.io.IOException;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Contenu d'une pièce jointe prêt à être diffusé par {@code GET|HEAD /api/attachments/{id}/
 * content} : taille enregistrée en base ({@code Content-Length}, AF19) et flux de l'objet, nul pour
 * {@code HEAD} (aucun téléchargement). À fermer par l'appelant.
 *
 * @param attachmentId identifiant de la pièce jointe (permis dans les journaux)
 * @param declaredSize {@code attachment.size}
 * @param stream flux de l'objet, ou nul pour {@code HEAD}
 */
public record AttachmentContent(long attachmentId, long declaredSize, @Nullable ObjectStream stream)
    implements AutoCloseable {

  /** Ferme le flux de l'objet, s'il existe. */
  @Override
  public void close() throws IOException {
    if (stream != null) {
      stream.close();
    }
  }
}

package com.taskora.attachment.domain.model;

import java.io.IOException;
import java.io.InputStream;

/** Lecture de l'orientation EXIF (balise 0x0112) d'un JPEG, sans bibliothèque. Squelette de T2. */
public final class ExifOrientation {
  private ExifOrientation() {}

  /**
   * Lit l'orientation.
   *
   * @param jpeg flux d'un JPEG
   * @return valeur de la balise, 1 si elle est absente ou illisible
   * @throws IOException si la lecture échoue
   */
  public static int read(InputStream jpeg) throws IOException {
    throw new UnsupportedOperationException("T2 : ExifOrientation.read");
  }
}

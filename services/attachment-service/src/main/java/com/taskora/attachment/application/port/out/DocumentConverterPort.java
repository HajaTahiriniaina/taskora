package com.taskora.attachment.application.port.out;

import java.nio.file.Path;

/** Conversion d'un document bureautique en PDF (A-ATT-23). Squelette de T3. */
public interface DocumentConverterPort {
  /**
   * Convertit {@code source} en PDF dans {@code target}.
   *
   * @param source original, fichier local
   * @param extension extension de l'original, en minuscules, sans point
   * @param target fichier recevant le PDF
   * @throws ConversionFailedException conversion en échec, quelle qu'en soit la cause
   */
  void convert(Path source, String extension, Path target);
}

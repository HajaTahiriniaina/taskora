package com.taskora.attachment.application.port.out;

import java.nio.file.Path;

/** Détection du type sur le contenu (A-ATT-3 point 1). */
public interface ContentTypeDetectorPort {
  /**
   * Type MIME du fichier, jamais nul ; un échec donne {@code application/octet-stream}.
   *
   * @param file fichier
   * @return type MIME
   */
  String detect(Path file);
}

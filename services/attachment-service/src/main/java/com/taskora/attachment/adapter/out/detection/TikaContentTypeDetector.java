package com.taskora.attachment.adapter.out.detection;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import java.nio.file.Path;

/**
 * Détection par signatures avec {@code tika-core} seul (A-ATT-3 point 1) : {@code TikaConfig} par
 * défaut, aucun analyseur, contenu seul (sans nom de fichier), lecture bornée au début du fichier.
 */
public final class TikaContentTypeDetector implements ContentTypeDetectorPort {

  @Override
  public String detect(Path file) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

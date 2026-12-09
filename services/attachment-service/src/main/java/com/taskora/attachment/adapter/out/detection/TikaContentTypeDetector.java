package com.taskora.attachment.adapter.out.detection;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.tika.detect.DefaultDetector;
import org.apache.tika.detect.Detector;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.ParseContext;

/**
 * Détection par signatures avec {@code tika-core} seul (A-ATT-3 point 1) : détecteur par défaut
 * ({@code DefaultDetector}, tika-core 4.2.0 n'a plus {@code TikaConfig}), aucun analyseur, contenu
 * seul (sans nom de fichier), lecture bornée au début du fichier par les détecteurs de Tika.
 */
public final class TikaContentTypeDetector implements ContentTypeDetectorPort {
  /** Repli de {@code finfo} : {@code ?: 'application/octet-stream'}. */
  static final String OCTET_STREAM = "application/octet-stream";

  private static final Detector DETECTOR = new DefaultDetector();

  @Override
  public String detect(Path file) {
    try (InputStream in = new BufferedInputStream(Files.newInputStream(file));
        TikaInputStream tis = TikaInputStream.get(in)) {
      // Aucune métadonnée : le nom du fichier ne doit jamais influencer le type (contenu seul).
      MediaType type = DETECTOR.detect(tis, new Metadata(), new ParseContext());
      return type == null ? OCTET_STREAM : type.getBaseType().toString();
    } catch (IOException | RuntimeException e) {
      return OCTET_STREAM;
    }
  }
}

package com.taskora.attachment.adapter.out.gotenberg;

import com.taskora.attachment.application.port.out.DocumentConverterPort;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/** Adaptateur Gotenberg (A-ATT-24). Squelette de T3 : le code réel reste à écrire. */
public class GotenbergDocumentConverter implements DocumentConverterPort {
  /**
   * Crée l'adaptateur.
   *
   * @param baseUrl {@code GOTENBERG_URL}
   * @param connectTimeout délai de connexion
   * @param timeout délai de la réponse complète
   * @param maxPdfBytes taille maximale du PDF rendu, en octets (incluse)
   */
  public GotenbergDocumentConverter(
      URI baseUrl, Duration connectTimeout, Duration timeout, long maxPdfBytes) {
    // T3 : à implémenter.
  }

  @Override
  public void convert(Path source, String extension, Path target) {
    throw new UnsupportedOperationException("T3 : GotenbergDocumentConverter.convert");
  }
}

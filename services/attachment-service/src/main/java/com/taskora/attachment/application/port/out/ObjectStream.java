package com.taskora.attachment.application.port.out;

import java.io.Closeable;
import java.io.InputStream;

/** Flux d'un objet du stockage (A-ATT-14 point 4), jamais chargé en mémoire. Squelette de T1. */
public interface ObjectStream extends Closeable {
  /**
   * Octets de l'objet.
   *
   * @return flux à lire par blocs
   */
  InputStream body();

  /**
   * Taille de l'objet dans le stockage (peut différer de {@code attachment.size}).
   *
   * @return octets
   */
  long size();

  /** Abandonne la lecture sans vidanger le reste de l'objet (coupure du client). */
  void abort();
}

package com.taskora.attachment.application.port.out;

import java.io.Serial;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Conversion en échec (A-ATT-24 point 4) : 502 côté web. Squelette de T3. */
public class ConversionFailedException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param outcome classe d'échec ou statut, sans URL, nom, clé ni corps
   * @param cause cause éventuelle (jamais journalisée telle quelle)
   */
  public ConversionFailedException(String outcome, @Nullable Throwable cause) {
    super(outcome, cause);
  }
}

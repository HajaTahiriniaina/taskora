package com.taskora.notification.domain.push;

import java.util.Locale;

/** En-tête {@code Urgency} (RFC 8030). */
public enum Urgency {
  VERY_LOW,
  LOW,
  NORMAL,
  HIGH;

  /**
   * Valeur de l'en-tête.
   *
   * @return {@code very-low}, {@code low}, {@code normal} ou {@code high}
   */
  public String headerValue() {
    return name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}

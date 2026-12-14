package com.taskora.notification.domain.push;

import java.util.Arrays;

/** Remplissage du texte clair (N-ADR-4, comme {@code minishlink/web-push}). */
public final class PaddingRule {
  /** Taille visée du texte clair, délimiteur compris. */
  public static final int TARGET_LENGTH = 2820;

  /** Charge utile maximale. */
  public static final int MAX_PAYLOAD_LENGTH = 4078;

  private PaddingRule() {}

  /**
   * Enregistrement à chiffrer : charge, {@code 0x02}, puis des zéros jusqu'à {@link
   * #TARGET_LENGTH}.
   *
   * @param payload charge utile
   * @return enregistrement
   * @throws IllegalArgumentException charge de plus de {@link #MAX_PAYLOAD_LENGTH} octets
   */
  public static byte[] record(byte[] payload) {
    if (payload.length > MAX_PAYLOAD_LENGTH) {
      throw new IllegalArgumentException(
          "Charge utile de plus de " + MAX_PAYLOAD_LENGTH + " octets.");
    }
    byte[] record = Arrays.copyOf(payload, Math.max(TARGET_LENGTH, payload.length + 1));
    record[payload.length] = 2;
    return record;
  }
}

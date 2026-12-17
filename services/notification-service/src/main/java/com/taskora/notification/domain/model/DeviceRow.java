package com.taskora.notification.domain.model;

import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ligne de {@code push_subscription} lue pour la liste des appareils.
 *
 * @param id identifiant
 * @param kind type d'abonnement ({@code web})
 * @param device libellé, ou nul
 * @param endpoint endpoint (le hachage exposé en est recalculé, C-NF25)
 * @param createdAt création, heure murale de Paris
 * @param lastSuccessAt dernier succès d'envoi, heure murale de Paris, ou nul
 */
public record DeviceRow(
    long id,
    String kind,
    @Nullable String device,
    String endpoint,
    LocalDateTime createdAt,
    @Nullable LocalDateTime lastSuccessAt) {

  @Override
  public String toString() {
    return "DeviceRow[masqué]";
  }
}

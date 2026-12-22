package com.taskora.notification.application.port.in;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Appareil du compte ({@code Presenter::device}). L'ordre des composants est celui des membres
 * JSON.
 *
 * @param id identifiant
 * @param kind type d'abonnement ({@code web})
 * @param device libellé, ou nul
 * @param endpointHash SHA-256 minuscule de l'endpoint, recalculé
 * @param createdAt création, ATOM de Paris
 * @param lastSuccessAt dernier succès d'envoi, ATOM de Paris, ou nul
 */
public record DeviceView(
    long id,
    String kind,
    @Nullable String device,
    String endpointHash,
    String createdAt,
    @Nullable String lastSuccessAt) {}

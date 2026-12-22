package com.taskora.notification.application.port.out;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Revendications utiles d'un jeton dont la signature et les dates ont été vérifiées.
 *
 * @param uid revendication {@code uid} (jetons d'identity-service), ou {@code null}
 * @param username revendication {@code username} (= e-mail), ou {@code null}
 */
public record VerifiedToken(@Nullable Integer uid, @Nullable String username) {}

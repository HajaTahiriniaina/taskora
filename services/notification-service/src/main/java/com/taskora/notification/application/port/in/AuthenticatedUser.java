package com.taskora.notification.application.port.in;

/**
 * Appelant authentifié, relu dans {@code taskora.user} (jamais pris dans le jeton).
 *
 * @param id compte
 * @param email e-mail stocké
 */
public record AuthenticatedUser(long id, String email) {}

package com.taskora.attachment.domain.model;

/**
 * Colonnes lues de {@code taskora.user} (jamais {@code password} ni {@code roles}).
 *
 * @param id identifiant
 * @param email adresse
 * @param name nom
 * @param avatarColor couleur
 */
public record UserSummaryRow(long id, String email, String name, String avatarColor) {}

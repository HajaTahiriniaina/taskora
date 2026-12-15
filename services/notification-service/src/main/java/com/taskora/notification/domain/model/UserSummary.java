package com.taskora.notification.domain.model;

/**
 * Acteur d'une notification ({@code Presenter::user}).
 *
 * @param id identifiant
 * @param name nom
 * @param email adresse
 * @param avatarColor couleur
 */
public record UserSummary(int id, String name, String email, String avatarColor) {}

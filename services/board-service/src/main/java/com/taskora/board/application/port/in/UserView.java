package com.taskora.board.application.port.in;

/**
 * Utilisateur exposé tel que {@code Presenter::user} de Symfony (assigné, auteur, créateur,
 * déposant), relu dans {@code taskora.user} à chaque requête.
 *
 * @param id compte
 * @param name nom actuel
 * @param email e-mail actuel
 * @param avatarColor couleur actuelle
 */
public record UserView(int id, String name, String email, String avatarColor) {}

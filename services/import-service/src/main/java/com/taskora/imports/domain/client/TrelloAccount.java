package com.taskora.imports.domain.client;

/**
 * Compte Trello rendu par {@code members/me}.
 *
 * @param fullName nom complet (vide si illisible)
 * @param username identifiant (vide si illisible)
 */
public record TrelloAccount(String fullName, String username) {}

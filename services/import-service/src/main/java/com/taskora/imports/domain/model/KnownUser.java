package com.taskora.imports.domain.model;

/**
 * Utilisateur rapprochable par nom (IF11) : l'importateur d'abord, puis les personnes qui partagent
 * un tableau avec lui, par {@code id} croissant (I-ADR-2, ID1).
 *
 * @param id identifiant
 * @param name nom complet
 */
public record KnownUser(long id, String name) {}

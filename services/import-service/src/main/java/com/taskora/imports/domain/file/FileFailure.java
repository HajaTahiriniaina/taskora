package com.taskora.imports.domain.file;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Fichier en échec.
 *
 * @param id identifiant dans la file
 * @param name nom
 * @param error motif
 * @param cardId carte
 */
public record FileFailure(long id, String name, @Nullable String error, long cardId) {}

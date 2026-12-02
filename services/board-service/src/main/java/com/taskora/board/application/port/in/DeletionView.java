package com.taskora.board.application.port.in;

import java.time.OffsetDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Mise à la corbeille (schéma {@code DeletionFields}).
 *
 * @param deletedAt instant de mise à la corbeille (Paris)
 * @param deletedBy nom de l'auteur, ou {@code null}
 * @param purgeAt {@code deletedAt} + 30 jours calendaires (Paris)
 */
public record DeletionView(
    OffsetDateTime deletedAt, @Nullable String deletedBy, OffsetDateTime purgeAt) {}

package com.taskora.notification.domain.model;

import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ligne de {@code taskora.notification} avec ses jointures (N-ADR-2).
 *
 * @param id identifiant
 * @param type type stocké
 * @param message texte
 * @param read lue
 * @param actor acteur, nul si supprimé
 * @param boardId tableau
 * @param boardTitle titre du tableau, nul sans tableau
 * @param cardId carte
 * @param createdAt heure murale de Paris
 */
public record NotificationRow(
    int id,
    String type,
    String message,
    boolean read,
    @Nullable UserSummary actor,
    @Nullable Integer boardId,
    @Nullable String boardTitle,
    @Nullable Integer cardId,
    LocalDateTime createdAt) {}

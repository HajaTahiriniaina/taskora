package com.taskora.board.application.port.in;

import java.time.OffsetDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Commentaire exposé (schéma {@code Comment}).
 *
 * @param id commentaire
 * @param content contenu nettoyé
 * @param author auteur (utilisateur ou externe), ou {@code null} si le compte n'existe plus
 * @param createdAt création (Paris)
 */
public record CommentView(
    int id, String content, @Nullable ActorView author, OffsetDateTime createdAt) {}

package com.taskora.board.domain.policy;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Accès à un commentaire, chargé par une seule requête : indicateurs de sa carte, de sa liste et de
 * son tableau, adhésion de l'appelant, auteur et carte du commentaire.
 *
 * @param access vue d'accès de la carte du commentaire ({@link ChildAccessView#missing()} si le
 *     commentaire n'existe pas)
 * @param author auteur ({@code author_id}), ou {@code null} si le commentaire n'existe pas
 * @param card carte du commentaire, ou {@code null} si le commentaire n'existe pas
 */
public record CommentAccessView(
    ChildAccessView access, @Nullable UserId author, @Nullable CardId card) {}

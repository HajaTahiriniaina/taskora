package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CommentMentions;
import com.taskora.board.domain.model.UserId;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Données de la notification d'un commentaire.
 *
 * @param board tableau de la carte
 * @param cardTitle titre de la carte
 * @param assignees assignés, id croissant
 * @param creator créateur de la carte, ou {@code null}
 * @param members membres du tableau, id croissant
 * @param authorName nom de l'auteur
 */
public record CommentContext(
    BoardId board,
    String cardTitle,
    List<UserId> assignees,
    @Nullable UserId creator,
    List<CommentMentions.Member> members,
    String authorName) {}

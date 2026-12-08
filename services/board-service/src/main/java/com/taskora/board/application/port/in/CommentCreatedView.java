package com.taskora.board.application.port.in;

import java.util.List;

/**
 * Réponse 201 de {@code addComment} (schéma {@code CommentCreated}).
 *
 * @param comment commentaire créé ({@code Presenter::comment})
 * @param attachments pièces jointes créées par ce commentaire, ordre de création
 */
public record CommentCreatedView(CommentView comment, List<AttachmentView> attachments) {}

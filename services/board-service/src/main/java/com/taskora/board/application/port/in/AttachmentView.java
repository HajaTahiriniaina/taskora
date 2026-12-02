package com.taskora.board.application.port.in;

import java.time.OffsetDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Pièce jointe exposée (schéma {@code Attachment}, {@code Presenter::attachment}).
 *
 * @param id pièce jointe
 * @param name nom affiché
 * @param url {@code /uploads/} + clé de stockage
 * @param mime type MIME
 * @param size taille en octets
 * @param image la clé de stockage finit par {@code .png}, {@code .jpg}, {@code .gif} ou {@code
 *     .webp}
 * @param thumbUrl {@code /uploads/} + clé de la miniature, ou {@code null}
 * @param ext extension en minuscules du nom, sinon de la clé
 * @param commentId commentaire d'origine, ou {@code null}
 * @param uploader déposant, ou {@code null} si le compte n'existe plus
 * @param createdAt dépôt (Paris)
 */
public record AttachmentView(
    int id,
    String name,
    String url,
    @Nullable String mime,
    @Nullable Integer size,
    boolean image,
    @Nullable String thumbUrl,
    String ext,
    @Nullable Integer commentId,
    @Nullable UserView uploader,
    OffsetDateTime createdAt) {}

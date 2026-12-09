package com.taskora.board.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Clés de stockage d'une ligne {@code attachment} (colonnes {@code storage_key}, {@code thumb_key},
 * {@code preview_key}).
 *
 * @param attachmentId identifiant de la pièce jointe
 * @param original clé de l'objet d'origine
 * @param thumbnail clé de la miniature, ou {@code null}
 * @param preview clé de l'aperçu, ou {@code null}
 */
public record AttachmentFileKeys(
    long attachmentId,
    @Nullable String original,
    @Nullable String thumbnail,
    @Nullable String preview) {}

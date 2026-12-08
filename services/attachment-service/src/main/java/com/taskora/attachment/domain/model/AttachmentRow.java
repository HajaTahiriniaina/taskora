package com.taskora.attachment.domain.model;

import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ligne de {@code taskora.attachment} (AF1) et auteur joint.
 *
 * @param id identifiant
 * @param cardId carte
 * @param uploaderId auteur (nul : compte supprimé ou import)
 * @param commentId commentaire d'origine
 * @param name nom affiché
 * @param storageKey clé de l'original
 * @param mimeType type enregistré
 * @param size taille en base
 * @param thumbKey clé de la miniature
 * @param previewKey clé de l'aperçu PDF
 * @param createdAt heure murale de Paris
 * @param uploader auteur lu dans {@code taskora.user}, nul s'il n'existe plus
 */
public record AttachmentRow(
    long id,
    long cardId,
    @Nullable Long uploaderId,
    @Nullable Long commentId,
    String name,
    String storageKey,
    String mimeType,
    long size,
    @Nullable String thumbKey,
    @Nullable String previewKey,
    LocalDateTime createdAt,
    @Nullable UserSummaryRow uploader) {}

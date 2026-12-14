package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Résultat de la requête d'accès d'une pièce jointe (A-ATT-6 point 2) : la pièce, la corbeille de
 * sa carte, de sa liste, du tableau de la liste et du tableau de la carte, et le rôle du demandeur.
 *
 * @param attachmentId identifiant de la pièce jointe
 * @param storageKey clé de l'original
 * @param size taille enregistrée en base (AF19)
 * @param cardTrashed la carte est dans la corbeille
 * @param listTrashed la liste est dans la corbeille
 * @param listBoardTrashed le tableau de la liste est dans la corbeille
 * @param cardBoardTrashed le tableau de la carte est dans la corbeille
 * @param role rôle du demandeur dans le tableau de la carte, nul s'il n'en est pas membre
 */
public record AttachmentAccess(
    long attachmentId,
    String storageKey,
    long size,
    boolean cardTrashed,
    boolean listTrashed,
    boolean listBoardTrashed,
    boolean cardBoardTrashed,
    @Nullable String role) {}

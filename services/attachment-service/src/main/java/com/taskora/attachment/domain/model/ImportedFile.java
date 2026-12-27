package com.taskora.attachment.domain.model;

/**
 * Résultat d'une copie, enregistré dans le reçu.
 *
 * @param attachmentId pièce jointe créée
 * @param key clé de l'original
 * @param image image reconnue
 */
public record ImportedFile(int attachmentId, String key, boolean image) {}

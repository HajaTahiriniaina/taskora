package com.taskora.imports.domain.file;

/**
 * Compteurs de la file d'un tableau.
 *
 * @param pending fichiers en attente
 * @param done fichiers copiés
 * @param failed fichiers en échec
 * @param total tous les fichiers
 * @param pendingBytes octets annoncés des fichiers en attente
 */
public record FileCounts(long pending, long done, long failed, long total, long pendingBytes) {}

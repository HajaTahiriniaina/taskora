package com.taskora.board.domain.model;

/**
 * Objet du stockage tel que l'inspection de Symfony le décrit ({@code
 * symfony.internal.yaml#inspectStorageObjects}), sans troncature.
 *
 * @param type type MIME du stockage
 * @param size taille en octets (peut dépasser {@code Integer.MAX_VALUE})
 */
public record StoredObject(String type, long size) {}

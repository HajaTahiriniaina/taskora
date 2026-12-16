package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Pièce jointe vue par l'aperçu (A-ATT-23) : ligne d'accès, nom et clé d'aperçu lus par la même
 * requête.
 *
 * @param access ligne d'accès
 * @param name nom de la pièce jointe
 * @param previewKey valeur de {@code preview_key}, nulle sans aperçu
 */
public record PreviewCandidate(AttachmentAccess access, String name, @Nullable String previewKey) {}

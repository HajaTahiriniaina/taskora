package com.taskora.attachment.domain.model;

/**
 * Miniature à produire (A-ATT-21 point 1).
 *
 * @param width largeur cible, après orientation
 * @param height hauteur cible, après orientation
 * @param orientation orientation EXIF appliquée (1, 3, 6 ou 8)
 */
public record ThumbnailPlan(int width, int height, int orientation) {}

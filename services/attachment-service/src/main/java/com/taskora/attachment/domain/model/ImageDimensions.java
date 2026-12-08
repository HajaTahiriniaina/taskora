package com.taskora.attachment.domain.model;

/**
 * Résultat de {@code getimagesize} : largeur, hauteur et type {@code IMAGETYPE_*} de PHP (GIF 1,
 * JPEG 2, PNG 3, WEBP 18).
 *
 * @param width largeur
 * @param height hauteur
 * @param imageType constante {@code IMAGETYPE_*}
 */
public record ImageDimensions(int width, int height, int imageType) {}

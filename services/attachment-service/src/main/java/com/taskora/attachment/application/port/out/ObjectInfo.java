package com.taskora.attachment.application.port.out;

/**
 * Taille et type d'un objet du stockage.
 *
 * @param size taille en octets
 * @param type type ({@code application/octet-stream} à défaut)
 */
public record ObjectInfo(long size, String type) {}

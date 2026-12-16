package com.taskora.attachment.application.port.in;

import java.nio.file.Path;

/**
 * Fichier reçu, déjà sur disque.
 *
 * @param clientName nom envoyé par le client, avant réduction
 * @param path fichier temporaire
 * @param size taille en octets
 */
public record UploadedFile(String clientName, Path path, long size) {}

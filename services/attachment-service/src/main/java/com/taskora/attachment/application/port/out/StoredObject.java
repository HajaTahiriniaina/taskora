package com.taskora.attachment.application.port.out;

import java.time.Instant;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Objet trouvé dans le stockage, conforme ou non au motif des clés.
 *
 * @param path chemin relatif au préfixe (S3) ou à la racine (local) de cette installation
 * @param lastModified date de l'objet, ou {@code null} si le stockage ne la donne pas
 */
public record StoredObject(String path, @Nullable Instant lastModified) {}

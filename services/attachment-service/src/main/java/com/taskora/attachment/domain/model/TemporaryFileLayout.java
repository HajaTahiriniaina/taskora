package com.taskora.attachment.domain.model;

/**
 * Nommage et permissions des fichiers temporaires du service, partagés par les adaptateurs qui les
 * créent (envois, miniatures) et par la purge des orphelins.
 */
public final class TemporaryFileLayout {
  /** Dossier propre au service, sous {@code java.io.tmpdir}. */
  public static final String DIRECTORY = "taskora-attachment-tmp";

  /** Préfixe des fichiers d'envoi. */
  public static final String UPLOAD_PREFIX = "taskora-upload-";

  /** Préfixe des miniatures. */
  public static final String THUMBNAIL_PREFIX = "taskora-thumb-";

  /** Préfixe des originaux et des PDF de l'aperçu. */
  public static final String PREVIEW_PREFIX = "taskora-preview-";

  /** Permissions POSIX du dossier ({@code 0700}). */
  public static final String DIRECTORY_PERMISSIONS = "rwx------";

  /** Permissions POSIX des fichiers ({@code 0600}). */
  public static final String FILE_PERMISSIONS = "rw-------";

  private TemporaryFileLayout() {}
}

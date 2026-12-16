package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.UploadRichTextFileUseCase;
import com.taskora.attachment.application.port.in.UploadedFile;

/** Fichier du texte riche : détection et écriture de l'objet, rien d'autre (AF28). */
public final class UploadRichTextFileService implements UploadRichTextFileUseCase {
  private final FileIngestion ingestion;

  /**
   * Crée le service.
   *
   * @param ingestion détection et écriture
   */
  public UploadRichTextFileService(FileIngestion ingestion) {
    this.ingestion = ingestion;
  }

  @Override
  public RichTextUpload upload(UploadedFile file) {
    FileIngestion.StoredFile stored = ingestion.store(file);
    return new RichTextUpload(
        "/uploads/" + stored.key(), stored.name(), stored.mime(), stored.size(), stored.image());
  }
}

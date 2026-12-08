package com.taskora.attachment.domain.model;

import java.time.ZoneId;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Représentation d'une pièce jointe ({@code Presenter::attachment}), 11 champs.
 *
 * @param id identifiant
 * @param name nom
 * @param url {@code /uploads/<clé>}
 * @param mime type enregistré
 * @param size taille
 * @param image d'après l'extension de la clé
 * @param thumbUrl URL de la miniature ou nul
 * @param ext extension du nom, sinon de la clé, en minuscules
 * @param commentId commentaire d'origine ou nul
 * @param uploader auteur ou nul
 * @param createdAt date ATOM avec le décalage du fuseau historique
 */
public record AttachmentView(
    long id,
    String name,
    String url,
    String mime,
    long size,
    boolean image,
    @Nullable String thumbUrl,
    String ext,
    @Nullable Long commentId,
    @Nullable UserSummaryRow uploader,
    String createdAt) {

  /**
   * Construit la représentation d'une ligne.
   *
   * @param row ligne
   * @param legacyZone fuseau historique ({@code LEGACY_ZONE}, {@code Europe/Paris})
   * @return représentation
   */
  public static AttachmentView of(AttachmentRow row, ZoneId legacyZone) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

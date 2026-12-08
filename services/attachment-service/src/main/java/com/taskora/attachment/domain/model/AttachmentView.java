package com.taskora.attachment.domain.model;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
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
  /** {@code DATE_ATOM} : {@code Y-m-d\TH:i:sP}, décalage {@code +00:00} et jamais {@code Z}. */
  private static final DateTimeFormatter ATOM =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

  /**
   * Construit la représentation d'une ligne.
   *
   * @param row ligne
   * @param legacyZone fuseau historique ({@code LEGACY_ZONE}, {@code Europe/Paris})
   * @return représentation
   */
  public static AttachmentView of(AttachmentRow row, ZoneId legacyZone) {
    String thumbKey = row.thumbKey();
    return new AttachmentView(
        row.id(),
        row.name(),
        "/uploads/" + row.storageKey(),
        row.mimeType(),
        row.size(),
        AttachmentNaming.isImage(row.storageKey()),
        thumbKey == null || PhpString.falsy(thumbKey) ? null : "/uploads/" + thumbKey,
        AttachmentNaming.extension(row.name(), row.storageKey()),
        row.commentId(),
        row.uploader(),
        atom(row.createdAt(), legacyZone));
  }

  /**
   * {@code DateTimeImmutable::format(DATE_ATOM)} d'une colonne {@code DATETIME} lue par Doctrine
   * dans le fuseau historique : heure inexistante décalée vers l'avant, heure ambiguë au décalage
   * le plus récent (constaté par l'oracle O12 : {@code 2026-10-25 02:30:00} → {@code +01:00}).
   */
  private static String atom(LocalDateTime wall, ZoneId zone) {
    return ZonedDateTime.of(wall.truncatedTo(ChronoUnit.SECONDS), zone)
        .withLaterOffsetAtOverlap()
        .format(ATOM);
  }
}

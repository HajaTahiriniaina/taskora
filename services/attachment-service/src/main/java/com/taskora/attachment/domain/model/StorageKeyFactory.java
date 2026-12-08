package com.taskora.attachment.domain.model;

import java.time.YearMonth;
import java.util.Map;

/**
 * Partie déterministe de {@code Uploads::storeLocal} (A-ATT-4 point 2) : nom affiché, extension,
 * drapeau {@code image} et clé {@code AAAA/MM/<hex>/<base>[.<ext>]}.
 */
public final class StorageKeyFactory {
  /** {@code Uploads::INLINE} : extension affichable → type attendu du contenu. */
  static final Map<String, String> INLINE =
      Map.of(
          "png", "image/png",
          "jpg", "image/jpeg",
          "gif", "image/gif",
          "webp", "image/webp",
          "pdf", "application/pdf");

  private static final String DEFAULT_NAME = "fichier";
  private static final int MAX_EXTENSION = 10;
  private static final int MAX_BASE = 100;
  private static final int MAX_NAME = 255;

  private StorageKeyFactory() {}

  /**
   * Calcule l'objet à écrire.
   *
   * @param originalName nom envoyé par le client
   * @param content type détecté et dimensions d'image
   * @param randomHex 32 caractères hexadécimaux minuscules (16 octets de {@code SecureRandom})
   * @param parisMonth mois courant en heure de Paris
   * @param slugger translittération ({@code AsciiSlugger})
   * @return nom, extension, image et clé
   */
  public static NewObject create(
      String originalName,
      DetectedContent content,
      String randomHex,
      YearMonth parisMonth,
      Slugger slugger) {
    // trim(str_replace(["\0", '/', '\\'], '', $originalName)) ?: 'fichier'
    String cleaned =
        PhpString.trim(originalName.replace("\0", "").replace("/", "").replace("\\", ""));
    String original = PhpString.falsy(cleaned) ? DEFAULT_NAME : cleaned;

    String ext = PhpString.asciiLower(PhpString.asciiAlnumOnly(PhpPathinfo.extension(original)));
    ext = ext.substring(0, Math.min(MAX_EXTENSION, ext.length()));
    boolean image = content.image();
    String inlineType = INLINE.get(ext);
    if (image) {
      ext = content.imageExtension().orElse(ext);
    } else if (inlineType != null && !inlineType.equals(content.mime())) {
      // « photo.png » qui n'est pas un PNG, « doc.pdf » qui n'est pas un PDF
      ext = "bin";
    }

    String slug = slugger.slug(PhpPathinfo.filename(original));
    String base = PhpString.ltrim(slug.substring(0, Math.min(MAX_BASE, slug.length())), ".-_");
    String safe = PhpString.falsy(base) ? DEFAULT_NAME : base;
    String finalExt = PhpString.falsy(ext) ? "" : ext;
    String key =
        String.format(
            "%04d/%02d/%s/%s%s",
            parisMonth.getYear(),
            parisMonth.getMonthValue(),
            randomHex,
            safe,
            finalExt.isEmpty() ? "" : "." + finalExt);
    return new NewObject(PhpString.mbSubstr(original, 0, MAX_NAME), finalExt, image, key);
  }

  /**
   * Objet à écrire.
   *
   * @param name nom affiché (255 points de code au plus)
   * @param ext extension finale (vide si aucune)
   * @param image vrai pour une image reconnue
   * @param key clé de stockage
   */
  public record NewObject(String name, String ext, boolean image, String key) {}
}

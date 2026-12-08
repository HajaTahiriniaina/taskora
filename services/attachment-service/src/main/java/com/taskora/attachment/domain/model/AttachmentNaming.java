package com.taskora.attachment.domain.model;

import java.util.regex.Pattern;

/** {@code Attachment::getExtension} et {@code Attachment::isImage} (A-ATT-4 point 5). */
public final class AttachmentNaming {
  /** {@code /\.(png|jpg|gif|webp)$/} : {@code $} sans D accepte un {@code \n} final. */
  private static final Pattern IMAGE =
      Pattern.compile("\\.(png|jpg|gif|webp)$", Pattern.UNIX_LINES);

  private AttachmentNaming() {}

  /**
   * Extension en minuscules du nom, sinon de la clé (piège de {@code "0"} compris).
   *
   * @param name nom affiché
   * @param storageKey clé de l'original
   * @return extension
   */
  public static String extension(String name, String storageKey) {
    String ext = PhpPathinfo.extension(name);
    return PhpString.asciiLower(PhpString.falsy(ext) ? PhpPathinfo.extension(storageKey) : ext);
  }

  /**
   * {@code /\.(png|jpg|gif|webp)$/} sur la clé, sensible à la casse.
   *
   * @param storageKey clé de l'original
   * @return vrai pour une image
   */
  public static boolean isImage(String storageKey) {
    return IMAGE.matcher(storageKey).find();
  }
}

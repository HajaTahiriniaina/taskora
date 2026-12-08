package com.taskora.attachment.domain.model;

/** {@code Attachment::getExtension} et {@code Attachment::isImage} (A-ATT-4 point 5). */
public final class AttachmentNaming {
  private AttachmentNaming() {}

  /**
   * Extension en minuscules du nom, sinon de la clé (piège de {@code "0"} compris).
   *
   * @param name nom affiché
   * @param storageKey clé de l'original
   * @return extension
   */
  public static String extension(String name, String storageKey) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code /\.(png|jpg|gif|webp)$/} sur la clé, sensible à la casse.
   *
   * @param storageKey clé de l'original
   * @return vrai pour une image
   */
  public static boolean isImage(String storageKey) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

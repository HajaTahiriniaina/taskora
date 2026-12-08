package com.taskora.board.adapter.out.persistence;

import java.util.regex.Pattern;

/**
 * Valeurs calculées de {@code Presenter::attachment}, communes à la fiche (T2) et à la réponse de
 * {@code addComment} (T4).
 */
public final class AttachmentRows {
  /** {@code Attachment::isImage} : {@code preg_match('/\.(png|jpg|gif|webp)$/')}. */
  private static final Pattern IMAGE_KEY = Pattern.compile("\\.(png|jpg|gif|webp)\\n?\\z");

  private AttachmentRows() {}

  /**
   * {@code Attachment::isImage}.
   *
   * @param storageKey clé de stockage
   * @return vrai si la clé finit par une extension d'image
   */
  public static boolean isImageKey(String storageKey) {
    return IMAGE_KEY.matcher(storageKey).find();
  }

  /**
   * {@code ext} de {@code Presenter::attachment} : extension du nom, sinon de la clé.
   *
   * @param name nom affiché
   * @param storageKey clé de stockage
   * @return extension en minuscules ASCII
   */
  public static String ext(String name, String storageKey) {
    String ext = extension(name);
    return ext.isEmpty() || "0".equals(ext) ? extension(storageKey) : ext;
  }

  /**
   * {@code strtolower(pathinfo($name, PATHINFO_EXTENSION))} : texte après le dernier point du nom
   * de base, minuscules ASCII seulement (PHP 8).
   *
   * @param name nom ou clé
   * @return extension
   */
  public static String extension(String name) {
    int slash = name.lastIndexOf('/');
    String base = name.substring(slash + 1);
    int dot = base.lastIndexOf('.');
    if (dot < 0) {
      return "";
    }
    StringBuilder out = new StringBuilder(base.length() - dot - 1);
    for (int i = dot + 1; i < base.length(); i++) {
      char c = base.charAt(i);
      out.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
    }
    return out.toString();
  }
}

package com.taskora.attachment.domain.model;

/** {@code pathinfo} et {@code basename} de PHP, octet par octet en locale C (A-ATT-4 point 5). */
public final class PhpPathinfo {
  private PhpPathinfo() {}

  /**
   * {@code pathinfo($s, PATHINFO_EXTENSION)}.
   *
   * @param path chemin
   * @return extension, ou chaîne vide
   */
  public static String extension(String path) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code pathinfo($s, PATHINFO_FILENAME)}.
   *
   * @param path chemin
   * @return nom sans extension
   */
  public static String filename(String path) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code basename($s)}.
   *
   * @param path chemin
   * @return dernier segment
   */
  public static String basename(String path) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

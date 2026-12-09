package com.taskora.attachment.domain.model;

/**
 * {@code pathinfo} et {@code basename} de PHP, octet par octet en locale C (A-ATT-4 point 5). Seuls
 * {@code /} et {@code .} (ASCII) sont des séparateurs : travailler sur les {@code char} Java donne
 * le même découpage que sur les octets UTF-8.
 */
public final class PhpPathinfo {
  private PhpPathinfo() {}

  /**
   * {@code pathinfo($s, PATHINFO_EXTENSION)}.
   *
   * @param path chemin
   * @return extension, ou chaîne vide
   */
  public static String extension(String path) {
    String base = basename(path);
    int dot = base.lastIndexOf('.');
    return dot < 0 ? "" : base.substring(dot + 1);
  }

  /**
   * {@code pathinfo($s, PATHINFO_FILENAME)}.
   *
   * @param path chemin
   * @return nom sans extension
   */
  public static String filename(String path) {
    String base = basename(path);
    int dot = base.lastIndexOf('.');
    return dot < 0 ? base : base.substring(0, dot);
  }

  /**
   * {@code basename($s)} ({@code php_basename}) : barres finales ignorées, puis dernier segment.
   *
   * @param path chemin
   * @return dernier segment
   */
  public static String basename(String path) {
    int end = path.length();
    while (end > 0 && path.charAt(end - 1) == '/') {
      end--;
    }
    int start = path.lastIndexOf('/', end - 1) + 1;
    return path.substring(start, end);
  }
}

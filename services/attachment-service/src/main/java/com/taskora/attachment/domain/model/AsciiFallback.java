package com.taskora.attachment.domain.model;

/** {@code Uploads::asciiFallback} (A-ATT-4 point 4). */
public final class AsciiFallback {
  private AsciiFallback() {}

  /**
   * Nom de repli ASCII d'un en-tête {@code Content-Disposition}.
   *
   * @param name nom affiché
   * @param slugger translittération
   * @return slug du nom sans extension ({@code fichier} à défaut) et extension nettoyée
   */
  public static String of(String name, Slugger slugger) {
    String ascii = slugger.slug(PhpPathinfo.filename(name));
    String ext = PhpString.asciiAlnumOnly(PhpPathinfo.extension(name));
    return (PhpString.falsy(ascii) ? "fichier" : ascii) + (PhpString.falsy(ext) ? "" : "." + ext);
  }
}

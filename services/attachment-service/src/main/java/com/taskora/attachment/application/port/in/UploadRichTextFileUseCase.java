package com.taskora.attachment.application.port.in;

/** {@code POST /api/uploads} (A-ATT-19, E6 : aucun tableau). Squelette de T2. */
public interface UploadRichTextFileUseCase {
  /**
   * Stocke un fichier du texte riche ; aucune ligne, aucune activité, aucune miniature.
   *
   * @param file fichier reçu
   * @return résultat
   */
  RichTextUpload upload(UploadedFile file);

  /**
   * Résultat de l'envoi.
   *
   * @param url {@code /uploads/<clé>}
   * @param name nom
   * @param mime type détecté
   * @param size taille
   * @param image type image et en-tête valide
   */
  record RichTextUpload(String url, String name, String mime, long size, boolean image) {}
}

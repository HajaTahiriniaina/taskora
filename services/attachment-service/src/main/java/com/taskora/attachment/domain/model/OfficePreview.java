package com.taskora.attachment.domain.model;

import java.util.Set;

/** {@code DocumentPreview::supports} : les 27 extensions de {@code DocumentPreview::OFFICE}. */
public final class OfficePreview {
  /** {@code DocumentPreview::OFFICE}, comparé strictement ({@code in_array(…, true)}). */
  private static final Set<String> OFFICE =
      Set.of(
          "doc", "docx", "docm", "dot", "dotx", "odt", "ott", "rtf", "wpd", "pages", "ppt", "pptx",
          "pptm", "pps", "ppsx", "pot", "potx", "odp", "otp", "key", "xls", "xlsx", "xlsm", "xlsb",
          "ods", "ots", "numbers");

  private OfficePreview() {}

  /**
   * Aperçu PDF possible pour cette extension.
   *
   * @param extension extension (déjà en minuscules par {@link AttachmentNaming#extension})
   * @return vrai si l'extension est bureautique
   */
  public static boolean supports(String extension) {
    return OFFICE.contains(extension);
  }
}

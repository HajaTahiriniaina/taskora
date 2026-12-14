package com.taskora.attachment.domain.model;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Affinage du type MIME par l'extension finale (Q-T0-1 = b, A-ATT-16) : règle pure, livrée en T1,
 * branchée en T2. Table fermée indexée par le type générique ; jamais d'affinage vers un type
 * affichable ({@code image/*}, {@code application/pdf}) ; tout autre couple est inchangé.
 */
public final class MimeRefinement {
  private static final String OOXML = "application/x-tika-ooxml";
  private static final String MSOFFICE = "application/x-tika-msoffice";
  private static final String ZIP = "application/zip";
  private static final String OCTET = "application/octet-stream";
  private static final String VND_OOXML = "application/vnd.openxmlformats-officedocument.";
  private static final String VND_ODF = "application/vnd.oasis.opendocument.";

  /** Extension finale → type officiel, par famille. */
  private static final Map<String, String> OOXML_TYPES = ooxml();

  private static final Map<String, String> OPEN_DOCUMENT_TYPES = openDocument();
  private static final Map<String, String> OLE_TYPES = ole();

  /** Type générique → extension finale → type affiné. */
  private static final Map<String, Map<String, String>> TABLE = table();

  private MimeRefinement() {}

  /**
   * Affine un type générique.
   *
   * @param detected type brut détecté (Tika)
   * @param finalExtension extension finale du nom ou de la clé, sans le point (casse indifférente)
   * @return type affiné, ou {@code detected} inchangé
   */
  public static String refine(String detected, String finalExtension) {
    Map<String, String> byExtension = TABLE.get(detected);
    if (byExtension == null) {
      return detected;
    }
    return byExtension.getOrDefault(finalExtension.toLowerCase(Locale.ROOT), detected);
  }

  private static Map<String, Map<String, String>> table() {
    Map<String, Map<String, String>> table = new HashMap<>();
    table.put(OOXML, OOXML_TYPES);
    table.put(MSOFFICE, OLE_TYPES);
    table.put("text/plain", Map.of("json", "application/json"));
    table.put("video/quicktime", Map.of("mp4", "video/mp4"));
    Map<String, String> zip = new HashMap<>(OOXML_TYPES);
    zip.putAll(OPEN_DOCUMENT_TYPES);
    table.put(ZIP, zip);
    Map<String, String> octet = new HashMap<>(zip);
    octet.putAll(OLE_TYPES);
    octet.put("mp4", "video/mp4");
    table.put(OCTET, octet);
    return table;
  }

  private static Map<String, String> ooxml() {
    Map<String, String> m = new HashMap<>();
    m.put("docx", VND_OOXML + "wordprocessingml.document");
    m.put("docm", "application/vnd.ms-word.document.macroEnabled.12");
    m.put("dotx", VND_OOXML + "wordprocessingml.template");
    m.put("dotm", "application/vnd.ms-word.template.macroEnabled.12");
    m.put("xlsx", VND_OOXML + "spreadsheetml.sheet");
    m.put("xlsm", "application/vnd.ms-excel.sheet.macroEnabled.12");
    m.put("xltx", VND_OOXML + "spreadsheetml.template");
    m.put("xltm", "application/vnd.ms-excel.template.macroEnabled.12");
    m.put("pptx", VND_OOXML + "presentationml.presentation");
    m.put("pptm", "application/vnd.ms-powerpoint.presentation.macroEnabled.12");
    m.put("ppsx", VND_OOXML + "presentationml.slideshow");
    m.put("ppsm", "application/vnd.ms-powerpoint.slideshow.macroEnabled.12");
    m.put("potx", VND_OOXML + "presentationml.template");
    m.put("potm", "application/vnd.ms-powerpoint.template.macroEnabled.12");
    return Map.copyOf(m);
  }

  private static Map<String, String> openDocument() {
    return Map.of(
        "odt", VND_ODF + "text",
        "ott", VND_ODF + "text-template",
        "ods", VND_ODF + "spreadsheet",
        "ots", VND_ODF + "spreadsheet-template",
        "odp", VND_ODF + "presentation",
        "otp", VND_ODF + "presentation-template");
  }

  private static Map<String, String> ole() {
    return Map.of(
        "doc", "application/msword",
        "dot", "application/msword",
        "xls", "application/vnd.ms-excel",
        "xlt", "application/vnd.ms-excel",
        "ppt", "application/vnd.ms-powerpoint",
        "pps", "application/vnd.ms-powerpoint",
        "pot", "application/vnd.ms-powerpoint");
  }
}

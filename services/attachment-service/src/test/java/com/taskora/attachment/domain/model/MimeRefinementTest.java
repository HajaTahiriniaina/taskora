package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Q-T0-1 = b (A-ATT-16) — {@link MimeRefinement#refine(String, String)} : table fermée indexée par
 * le type générique, invariants (jamais vers un type affichable, ni l'extension ni le drapeau
 * {@code image} ne changent), tout autre couple inchangé. Règle pure livrée en T1 et branchée en T2.
 */
class MimeRefinementTest {
  private static final String OOXML = "application/x-tika-ooxml";
  private static final String MSOFFICE = "application/x-tika-msoffice";
  private static final String ZIP = "application/zip";
  private static final String OCTET = "application/octet-stream";
  private static final String VND_OOXML = "application/vnd.openxmlformats-officedocument.";
  private static final String VND_ODF = "application/vnd.oasis.opendocument.";

  /** Extension finale → type officiel (OOXML puis OpenDocument puis OLE). */
  private static final Map<String, String> OFFICE = office();

  private static Map<String, String> office() {
    Map<String, String> m = new LinkedHashMap<>();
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
    return m;
  }

  private static final Map<String, String> OPEN_DOCUMENT =
      Map.of(
          "odt", VND_ODF + "text",
          "ott", VND_ODF + "text-template",
          "ods", VND_ODF + "spreadsheet",
          "ots", VND_ODF + "spreadsheet-template",
          "odp", VND_ODF + "presentation",
          "otp", VND_ODF + "presentation-template");

  private static final Map<String, String> OLE =
      Map.of(
          "doc", "application/msword",
          "dot", "application/msword",
          "xls", "application/vnd.ms-excel",
          "xlt", "application/vnd.ms-excel",
          "ppt", "application/vnd.ms-powerpoint",
          "pps", "application/vnd.ms-powerpoint",
          "pot", "application/vnd.ms-powerpoint");

  static Stream<Arguments> table() {
    java.util.ArrayList<Arguments> out = new java.util.ArrayList<>();
    OFFICE.forEach(
        (ext, type) -> {
          out.add(Arguments.of(OOXML, ext, type));
          out.add(Arguments.of(ZIP, ext, type));
          out.add(Arguments.of(OCTET, ext, type));
        });
    OPEN_DOCUMENT.forEach(
        (ext, type) -> {
          out.add(Arguments.of(ZIP, ext, type));
          out.add(Arguments.of(OCTET, ext, type));
        });
    OLE.forEach(
        (ext, type) -> {
          out.add(Arguments.of(MSOFFICE, ext, type));
          out.add(Arguments.of(OCTET, ext, type));
        });
    out.add(Arguments.of("text/plain", "json", "application/json"));
    out.add(Arguments.of("video/quicktime", "mp4", "video/mp4"));
    out.add(Arguments.of(OCTET, "mp4", "video/mp4"));
    return out.stream();
  }

  @ParameterizedTest(name = "{0} + .{1} → {2}")
  @MethodSource("table")
  @DisplayName("Q-T0-1 — affinage : type générique + extension finale → type officiel (table A-ATT-16)")
  void refines(String detected, String ext, String expected) {
    assertThat(MimeRefinement.refine(detected, ext)).isEqualTo(expected);
  }

  @Test
  @DisplayName("Q-T0-1 — affinage : l'extension finale est lue sans tenir compte de la casse")
  void extensionIsCaseInsensitive() {
    assertThat(MimeRefinement.refine(OOXML, "DOCX")).isEqualTo(OFFICE.get("docx"));
    assertThat(MimeRefinement.refine(ZIP, "OdT")).isEqualTo(OPEN_DOCUMENT.get("odt"));
    assertThat(MimeRefinement.refine("text/plain", "JSON")).isEqualTo("application/json");
  }

  static Stream<Arguments> unchanged() {
    return Stream.of(
        Arguments.of("text/plain", "txt"),
        Arguments.of("text/plain", "csv"),
        Arguments.of("text/plain", "docx"),
        Arguments.of(OCTET, "json"),
        Arguments.of(OCTET, "bin"),
        Arguments.of(OCTET, ""),
        Arguments.of(ZIP, "zip"),
        Arguments.of(ZIP, "json"),
        Arguments.of(OOXML, "odt"),
        Arguments.of(OOXML, "pdf"),
        Arguments.of(MSOFFICE, "docx"),
        Arguments.of("video/quicktime", "mov"),
        Arguments.of("video/quicktime", "json"),
        Arguments.of("video/mp4", "docx"),
        Arguments.of("application/pdf", "docx"),
        Arguments.of("image/png", "docx"),
        Arguments.of("text/html", "json"),
        Arguments.of("message/rfc822", "eml"),
        Arguments.of("application/json", "json"),
        Arguments.of(VND_OOXML + "spreadsheetml.sheet", "docx"));
  }

  @ParameterizedTest(name = "{0} + .{1} inchangé")
  @MethodSource("unchanged")
  @DisplayName("Q-T0-1 — affinage : tout autre couple (type précis ou extension hors table) inchangé")
  void unchangedPairs(String detected, String ext) {
    assertThat(MimeRefinement.refine(detected, ext)).isEqualTo(detected);
  }

  @Test
  @DisplayName(
      "Q-T0-1 — invariant : jamais d'affinage vers un type affichable (image/*, application/pdf),"
          + " quel que soit le couple (types génériques × extensions de la table et affichables)")
  void neverDisplayable() {
    List<String> generics =
        List.of(OOXML, MSOFFICE, ZIP, OCTET, "text/plain", "video/quicktime", "text/html");
    List<String> extensions =
        List.of(
            "png", "jpg", "jpeg", "gif", "webp", "pdf", "svg", "html", "bin", "txt", "json", "mp4",
            "docx", "xlsx", "pptx", "odt", "doc", "xls", "ppt", "zip", "csv", "eml", "");
    for (String generic : generics) {
      for (String ext : extensions) {
        String refined = MimeRefinement.refine(generic, ext);
        assertThat(refined).as("%s + .%s", generic, ext).doesNotStartWith("image/");
        assertThat(refined).as("%s + .%s", generic, ext).isNotEqualTo("application/pdf");
      }
    }
  }

  @Test
  @DisplayName(
      "Q-T0-1 — invariant : le type raffiné est toujours non vide, et un type déjà précis (non"
          + " générique) n'est jamais modifié")
  void preciseTypesNeverChange() {
    for (String precise :
        List.of("image/png", "image/jpeg", "application/pdf", "audio/mpeg", "video/mp4", "text/csv")) {
      for (String ext : List.of("docx", "json", "mp4", "odt", "xls", "png")) {
        assertThat(MimeRefinement.refine(precise, ext)).isEqualTo(precise);
      }
    }
  }
}

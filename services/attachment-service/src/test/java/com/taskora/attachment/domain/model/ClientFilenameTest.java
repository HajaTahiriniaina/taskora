package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-ATTACH-045 — nom envoyé par le client réduit comme {@code php_ap_basename} : sous-chaîne après
 * le dernier {@code /} ou {@code \}. Seule la réduction est testée ici ; NUL, {@code trim}, nom par
 * défaut et troncature restent à {@link StorageKeyFactory}.
 */
class ClientFilenameTest {
  @ParameterizedTest(name = "« {0} » → « {1} »")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '"',
      value = {
        "dossier/sous/b.pdf|b.pdf",
        "C:\\x\\c.pdf|c.pdf",
        "a/b\\c.txt|c.txt",
        "a\\b/c.txt|c.txt",
        "rapport.pdf|rapport.pdf",
        "/etc/passwd|passwd",
        "../../x.pdf|x.pdf",
        "Échéancier/été.pdf|été.pdf",
        "dossier/|''",
        "dossier\\|''",
        "/|''",
        ".htaccess|.htaccess",
        "dir/.htaccess|.htaccess",
        "\"   \"|\"   \"",
        "\"a b/ c \"|\" c \""
      })
  @DisplayName(
      "SC-ATTACH-045 — nom réduit après le dernier « / » ou « \\ » (php_ap_basename), le reste est conservé tel quel")
  void reduces(String raw, String expected) {
    assertThat(ClientFilename.of(raw)).isEqualTo("''".equals(expected) ? "" : expected);
  }

  @org.junit.jupiter.api.Test
  @DisplayName(
      "SC-ATTACH-045 — NUL, blancs et longueur ne sont pas traités ici (StorageKeyFactory s'en charge)")
  void keepsNulAndLength() {
    assertThat(ClientFilename.of("a/nul\u0000.txt")).isEqualTo("nul\u0000.txt");
    String long300 = "d/" + "n".repeat(300);
    assertThat(ClientFilename.of(long300)).hasSize(300);
    assertThat(ClientFilename.of("")).isEmpty();
  }

  @org.junit.jupiter.api.Test
  @DisplayName(
      "SC-ATTACH-045 — le nom réduit passe ensuite par StorageKeyFactory : dossier/sous/b.pdf et C:\\x\\c.pdf donnent b.pdf et c.pdf")
  void thenStorageKeyFactory() {
    DetectedContent pdf = DetectedContent.of("application/pdf", java.util.Optional.empty());
    var slugger = new com.taskora.attachment.adapter.out.text.IcuAsciiSlugger();
    var key =
        StorageKeyFactory.create(
            ClientFilename.of("dossier/sous/b.pdf"),
            pdf,
            "0123456789abcdef0123456789abcdef",
            java.time.YearMonth.of(2026, 12),
            slugger);
    assertThat(key.name()).isEqualTo("b.pdf");
    assertThat(key.key()).isEqualTo("2026/12/0123456789abcdef0123456789abcdef/b.pdf");
    var win =
        StorageKeyFactory.create(
            ClientFilename.of("C:\\x\\c.pdf"),
            pdf,
            "0123456789abcdef0123456789abcdef",
            java.time.YearMonth.of(2026, 12),
            slugger);
    assertThat(win.name()).isEqualTo("c.pdf");
  }
}

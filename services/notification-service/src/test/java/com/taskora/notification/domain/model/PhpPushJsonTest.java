package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-NOTIF-011 — encodage {@code json_encode} des charges utiles (N-ADR-8 point 3). */
class PhpPushJsonTest {

  private static String bs(String s) {
    return s.replace('~', '\\');
  }

  @ParameterizedTest(name = "code point {0} → {1}")
  @CsvSource({
    "34, ~\"",
    "92, ~~",
    "8, ~b",
    "9, ~t",
    "10, ~n",
    "12, ~f",
    "13, ~r",
    "1, ~u0001",
    "31, ~u001f",
    "8232, ~u2028",
    "8233, ~u2029"
  })
  @DisplayName("SC-NOTIF-011 échappements de PHP")
  void escapes(int codePoint, String expected) {
    String value = new String(Character.toChars(codePoint));
    assertThat(PhpPushJson.encode(value, true)).isEqualTo("\"" + bs(expected) + "\"");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-011 Unicode et caractères HTML non échappés ; barre oblique selon l'option ;"
          + " ordre des membres conservé")
  void unicodeSlashesAndOrder() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("z", "é€😀<&'>/" + (char) 127);
    m.put("a", 2147483647);
    assertThat(PhpPushJson.encode(m, true))
        .isEqualTo("{\"z\":\"é€😀<&'>/" + (char) 127 + "\",\"a\":2147483647}");
    assertThat(PhpPushJson.encode("a/b", false)).isEqualTo("\"a" + bs("~/") + "b\"");
  }
}

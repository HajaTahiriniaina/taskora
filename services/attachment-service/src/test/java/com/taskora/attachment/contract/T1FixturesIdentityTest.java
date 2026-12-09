package com.taskora.attachment.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-037 — les pages de référence de T1 ({@code docs/contracts/fixtures/attachment-service/
 * t1/}) sont <b>copiées</b> sans modification dans {@code src/test/resources/t1/} : même ensemble
 * de fichiers, mêmes octets. Tailles et empreintes (16 premiers hex) de la table du README du
 * dossier.
 */
class T1FixturesIdentityTest {
  private static final Path REFERENCE =
      Path.of("..", "..", "docs", "contracts", "fixtures", "attachment-service", "t1");
  private static final Map<String, Long> SIZES =
      Map.of(
          "error-404.html", 993L,
          "error-400.html", 997L,
          "error-500.html", 1017L,
          "redirect-301-exemple.html", 562L);
  private static final Map<String, String> SHA16 =
      Map.of(
          "error-404.html", "25d3409669519dee",
          "error-400.html", "970cf9a798715ece",
          "error-500.html", "8fb39446777baac5",
          "redirect-301-exemple.html", "2027c5cdab935f9f");

  private static List<String> names(Path dir) throws IOException {
    try (Stream<Path> files = Files.list(dir)) {
      return new TreeSet<>(files.map(p -> p.getFileName().toString()).toList()).stream().toList();
    }
  }

  static Stream<String> files() throws IOException {
    return names(REFERENCE).stream();
  }

  private static byte[] resource(String name) throws IOException {
    try (InputStream in = T1FixturesIdentityTest.class.getResourceAsStream("/t1/" + name)) {
      assertThat(in).as("src/test/resources/t1/%s", name).isNotNull();
      return in.readAllBytes();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-037 — src/test/resources/t1 contient exactement les fichiers de référence")
  void sameFileSet() throws IOException {
    Path copy = Path.of("src", "test", "resources", "t1");
    assertThat(names(copy)).isEqualTo(names(REFERENCE));
    assertThat(names(REFERENCE)).contains("error-404.html", "redirect.html.tmpl");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("files")
  @DisplayName("SC-ATTACH-037 — copie identique octet pour octet à docs/contracts/fixtures")
  void byteForByte(String name) throws IOException {
    assertThat(resource(name)).isEqualTo(Files.readAllBytes(REFERENCE.resolve(name)));
  }

  @Test
  @DisplayName("SC-ATTACH-037 — tailles et empreintes du README (993, 997, 1017 et 562 octets)")
  void sizesAndDigests() throws Exception {
    for (Map.Entry<String, Long> e : SIZES.entrySet()) {
      byte[] bytes = resource(e.getKey());
      assertThat((long) bytes.length).as(e.getKey()).isEqualTo(e.getValue());
      String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
      assertThat(sha).as(e.getKey()).startsWith(SHA16.get(e.getKey()));
    }
  }

  @Test
  @DisplayName("SC-ATTACH-037 — aucun saut de ligne final dans les pages de référence")
  void noTrailingNewline() throws IOException {
    for (String name : SIZES.keySet()) {
      byte[] bytes = resource(name);
      assertThat(bytes[bytes.length - 1]).as(name).isNotEqualTo((byte) '\n');
    }
  }
}

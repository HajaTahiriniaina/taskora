package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-020 (critique) — {@link KeyPattern} identique à Symfony, contre l'oracle PHP : O1
 * ({@code Uploads::keyFromUrl}, jeu U) et O2 (correspondance de la route {@code /uploads/{key}} par
 * le {@code CompiledUrlMatcher} réel, chemins bruts encodés). Toute sortie de {@code fromUrl}
 * satisfait {@code matches} (A-ATT-4 point 1). Divergences voulues DV-1 : liste vide au départ.
 *
 * <p>Constat de l'oracle (08/12/2026) : {@code parse_url} remplace les caractères de contrôle (dont
 * {@code \n}, {@code \r}, {@code \t}, {@code \0}, {@code \x7f}) par {@code _} avant le {@code
 * preg_match} ; le {@code $} de PCRE n'est donc jamais atteint avec un {@code \n} final par {@code
 * keyFromUrl} ({@code …/x.pdf\n} donne la clé {@code …/x.pdf_}). La parité impose de reproduire ce
 * remplacement.
 */
class KeyPatternOracleTest {
  /**
   * DV-1 (A-ATT-10) : entrées de U pour lesquelles l'oracle renvoie une clé qui ne satisfait pas le
   * motif strict ; Java renvoie alors vide. Vide au départ : toute entrée ajoutée ici est relue par
   * BackAli et Paul.
   */
  static final Set<String> DV1_DIVERGENCES = Set.of();

  static Stream<Arguments> keyFromUrl() {
    return PhpOracle.results("t0-key-from-url.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  static Stream<Arguments> routes() {
    return PhpOracle.results("t0-route-match.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("keyFromUrl")
  @DisplayName("SC-ATTACH-020 — O1 : KeyPattern.fromUrl identique à Uploads::keyFromUrl (jeu U)")
  void fromUrlLikeSymfony(String url, JsonNode oracle) {
    JsonNode expected = PhpOracle.value(oracle);
    Optional<String> actual = KeyPattern.fromUrl(url);
    if (DV1_DIVERGENCES.contains(url)) {
      assertThat(actual).as("DV-1 : sortie hors motif → vide").isEmpty();
      return;
    }
    if (expected == null || expected.isNull()) {
      assertThat(actual).as("%s", url).isEmpty();
    } else {
      assertThat(actual).as("%s", url).contains(PhpOracle.str(expected));
    }
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("keyFromUrl")
  @DisplayName(
      "SC-ATTACH-020 — invariant : toute sortie de fromUrl satisfait matches ; toute sortie de"
          + " l'oracle hors motif est listée en DV-1")
  void fromUrlOutputsMatch(String url, JsonNode oracle) {
    KeyPattern.fromUrl(url)
        .ifPresent(k -> assertThat(KeyPattern.matches(k)).as("sortie %s", k).isTrue());
    JsonNode expected = PhpOracle.value(oracle);
    if (expected != null && !expected.isNull() && !KeyPattern.matches(PhpOracle.str(expected))) {
      assertThat(DV1_DIVERGENCES).as("sortie PHP hors motif non listée : %s", url).contains(url);
    }
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("routes")
  @DisplayName(
      "SC-ATTACH-020 — O2 : KeyPattern.matches identique à la route /uploads/{key} de Symfony"
          + " (chemin décodé par rawurldecode, modificateur D)")
  void matchesLikeRoute(String rawPath, JsonNode oracle) {
    String decoded = rawUrlDecodeLatin1(rawPath);
    if (!decoded.startsWith("/uploads/")) {
      assertThat(oracle.get("show").asBoolean()).as("hors /uploads/ : %s", rawPath).isFalse();
      return;
    }
    String candidate = decoded.substring("/uploads/".length());
    boolean show = oracle.get("show").asBoolean();
    assertThat(KeyPattern.matches(candidate)).as("%s", rawPath).isEqualTo(show);
    if (show) {
      assertThat(PhpOracle.str(PhpOracle.value(oracle).get("key"))).isEqualTo(candidate);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-020 — limites : \\n final refusé par matches (modificateur D), chiffres Unicode,"
          + " hexadécimal en majuscules, nom de 120 et 121 caractères, nom commençant par . - _")
  void limits() {
    String base = "2026/11/" + PhpOracle.HEX + "/";
    assertThat(KeyPattern.matches(base + "x.pdf")).isTrue();
    assertThat(KeyPattern.matches(base + "x.pdf\n")).isFalse();
    assertThat(KeyPattern.matches("2026/11/" + PhpOracle.HEX + ".png\n")).isFalse();
    assertThat(KeyPattern.matches("٢٠٢٦/١١/" + PhpOracle.HEX + "/x.pdf")).isFalse();
    assertThat(KeyPattern.matches("2026/11/" + PhpOracle.HEX.toUpperCase() + "/x.pdf")).isFalse();
    assertThat(KeyPattern.matches(base + "a" + "b".repeat(119))).isTrue();
    assertThat(KeyPattern.matches(base + "a" + "b".repeat(120))).isFalse();
    for (String p : List.of(".x.pdf", "-x.pdf", "_x.pdf", "", "x/y", "x\\y", "x y")) {
      assertThat(KeyPattern.matches(base + p)).as(p).isFalse();
    }
    assertThat(KeyPattern.matches("x" + base + "x.pdf")).as("correspondance totale").isFalse();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-020 — KeyPattern.REGEX identique à l'exigence de la route lue par l'oracle"
          + " (Uploads::KEY_PATTERN)")
  void regexIsSymfonyRequirement() {
    JsonNode header = PhpOracle.document("t0-route-match.json").get("header");
    String show = header.get("showRoute").asString();
    assertThat(KeyPattern.REGEX)
        .isEqualTo(header.get("routes").get(show).get("requirements").get("key").asString());
  }

  /** {@code rawurldecode} : %XX → octet ; chaque octet devient un caractère (motif ASCII seul). */
  static String rawUrlDecodeLatin1(String s) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] in = s.getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < in.length; i++) {
      if (in[i] == '%' && i + 2 < in.length && hex(in[i + 1]) >= 0 && hex(in[i + 2]) >= 0) {
        out.write(hex(in[i + 1]) * 16 + hex(in[i + 2]));
        i += 2;
      } else {
        out.write(in[i]);
      }
    }
    return out.toString(StandardCharsets.ISO_8859_1);
  }

  private static int hex(byte b) {
    return Character.digit((char) b, 16);
  }
}

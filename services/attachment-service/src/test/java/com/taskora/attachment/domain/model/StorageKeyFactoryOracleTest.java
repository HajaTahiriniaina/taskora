package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import com.taskora.attachment.adapter.out.random.SecureRandomHex;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.support.PhpOracle;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-021 (critique) — génération du nom, de l'extension, du drapeau {@code image} et de la
 * clé, contre l'oracle PHP O3 ({@code Uploads::storeLocal} réel, stockage bouchon) et O14 ({@code
 * AsciiSlugger::slug} réel). L'aléa et le mois sont fixés par le test ; la partie aléatoire réelle
 * vient de {@link SecureRandomHex} (16 octets), le mois de {@link LegacyClock#month()} (Paris).
 *
 * <p>Le type et les dimensions donnés à {@link DetectedContent} sont ceux de PHP (O3 et O4) : ce
 * test isole les règles de nommage ; la détection Java est couverte par SC-ATTACH-023.
 */
class StorageKeyFactoryOracleTest {
  private static final String HEX = "fedcba98765432100123456789abcdef";
  private static final YearMonth MONTH = YearMonth.of(2026, 12);
  private static final Slugger SLUGGER = new IcuAsciiSlugger();

  /**
   * DV-2 (D-ATT-9 = a, A-ATT-4 point 3) : entrées de {@code slug} dont la translittération peut
   * différer entre ICU de l'image PHP (78.1) et ICU4J 79.1 : écritures non latines et symboles hors
   * de la table {@code latin-ascii}. Aucun nom latin du corpus n'y figure. L'extension finale ne
   * diverge jamais, même pour ces noms.
   */
  static final Set<String> SLUG_DIVERGENCES =
      Set.of(
          "報告書",
          "отчёт",
          "Москва",
          "שלום",
          "東京",
          "日本語のファイル名",
          "Αθήνα",
          "مرحبا",
          "한국어",
          "emoji 🙂",
          "🙂 smile");

  static boolean slugTolerated(String originalName) {
    return SLUG_DIVERGENCES.stream().anyMatch(originalName::contains);
  }

  private static Map<String, Optional<ImageDimensions>> dimensions() {
    Map<String, Optional<ImageDimensions>> out = new HashMap<>();
    for (JsonNode r : PhpOracle.results("t0-sniff.json")) {
      JsonNode s = r.get("getimagesize");
      out.put(
          r.get("file").asString(),
          s.isArray()
              ? Optional.of(
                  new ImageDimensions(s.get(0).asInt(), s.get(1).asInt(), s.get(2).asInt()))
              : Optional.empty());
    }
    return out;
  }

  static Stream<Arguments> storeLocal() {
    Map<String, Optional<ImageDimensions>> dims = dimensions();
    List<Arguments> out = new ArrayList<>();
    for (JsonNode r : PhpOracle.results("t0-store-local.json")) {
      if (PhpOracle.isBinary(r.get("input"))) {
        continue; // nom non UTF-8 : non représentable en Java (voir nonUtf8InputsAreKnown)
      }
      out.add(
          Arguments.of(
              r.get("file").asString(),
              PhpOracle.str(r.get("input")),
              dims.get(r.get("file").asString()),
              r));
    }
    return out.stream();
  }

  static Stream<Arguments> slugs() {
    return PhpOracle.results("t0-slug.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("input")))
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  @ParameterizedTest(name = "[{index}] {0} sous le nom « {1} »")
  @MethodSource("storeLocal")
  @DisplayName(
      "SC-ATTACH-021 — O3 : nom affiché, extension, image et partie lisible de la clé identiques à"
          + " Uploads::storeLocal")
  void likeStoreLocal(
      String file, String originalName, Optional<ImageDimensions> dims, JsonNode oracle) {
    JsonNode v = PhpOracle.value(oracle);
    assertThat(v).as("storeLocal a réussi en PHP").isNotNull();
    DetectedContent content = DetectedContent.of(PhpOracle.str(v.get("mime")), dims);
    StorageKeyFactory.NewObject created =
        StorageKeyFactory.create(originalName, content, HEX, MONTH, SLUGGER);

    String tail = PhpOracle.str(v.get("keyTail"));
    String expectedExt = tail.contains(".") ? tail.substring(tail.lastIndexOf('.') + 1) : "";
    assertThat(created.name()).as("nom affiché").isEqualTo(PhpOracle.str(v.get("name")));
    assertThat(created.image()).as("image").isEqualTo(v.get("image").asBoolean());
    assertThat(created.ext()).as("extension finale (jamais de divergence)").isEqualTo(expectedExt);
    assertThat(created.key()).as("clé conforme au motif").matches(k -> KeyPattern.matches(k));
    assertThat(created.key()).startsWith("2026/12/" + HEX + "/");
    if (slugTolerated(originalName)) {
      assertThat(created.key())
          .as("DV-2 : seule la base du slug peut différer")
          .endsWith(expectedExt.isEmpty() ? "" : "." + expectedExt);
    } else {
      assertThat(created.key()).isEqualTo("2026/12/" + HEX + "/" + tail);
    }
  }

  @ParameterizedTest(name = "[{index}] « {0} »")
  @MethodSource("slugs")
  @DisplayName("SC-ATTACH-021 — O14 : IcuAsciiSlugger identique à AsciiSlugger::slug (hors DV-2)")
  void slugLikeSymfony(String input, JsonNode oracle) {
    String actual = SLUGGER.slug(input);
    if (SLUG_DIVERGENCES.contains(input)) {
      assertThat(actual).as("DV-2 : ASCII sûr").matches("[A-Za-z0-9-]*");
      return;
    }
    assertThat(actual).isEqualTo(PhpOracle.str(PhpOracle.value(oracle)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-021 — les noms non UTF-8 du jeu N sont refusés par Symfony (Invalid UTF-8) et ne"
          + " sont pas représentables en Java : ils sont exclus et comptés")
  void nonUtf8InputsAreKnown() {
    List<JsonNode> binary =
        PhpOracle.results("t0-store-local.json").stream()
            .filter(r -> PhpOracle.isBinary(r.get("input")))
            .toList();
    assertThat(binary).hasSize(1);
    assertThat(binary.getFirst().get("message").asString()).isEqualTo("Invalid UTF-8 string.");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-021 — limites : nom vide, « 0 », « ... » et « .htaccess » → fichier ;"
          + " extension coupée à 10 ; nom affiché coupé à 255 points de code")
  void limits() {
    DetectedContent text = DetectedContent.of("text/plain", Optional.empty());
    assertThat(StorageKeyFactory.create("", text, HEX, MONTH, SLUGGER).key())
        .isEqualTo("2026/12/" + HEX + "/fichier");
    assertThat(StorageKeyFactory.create("", text, HEX, MONTH, SLUGGER).name()).isEqualTo("fichier");
    assertThat(StorageKeyFactory.create("0", text, HEX, MONTH, SLUGGER).name())
        .isEqualTo("fichier");
    assertThat(StorageKeyFactory.create("x.abcdefghijk", text, HEX, MONTH, SLUGGER).ext())
        .isEqualTo("abcdefghij");
    String long256 = "é".repeat(252) + ".pdf";
    assertThat(
            StorageKeyFactory.create(long256, text, HEX, MONTH, SLUGGER)
                .name()
                .codePointCount(0, 255))
        .isEqualTo(255);
  }

  @ParameterizedTest(name = "{0} UTC → {1}")
  @CsvSource({
    "2026-12-31T23:30:00Z, 2027-01",
    "2026-12-31T22:59:59Z, 2026-12",
    "2026-03-31T21:59:59Z, 2026-03",
    "2026-03-31T22:30:00Z, 2026-04",
    "2026-03-29T01:30:00Z, 2026-03",
    "2026-10-31T22:30:00Z, 2026-10",
    "2026-10-31T23:30:00Z, 2026-11",
    "2026-10-25T00:30:00Z, 2026-10"
  })
  @DisplayName(
      "SC-ATTACH-021 — préfixe AAAA/MM en heure de Paris (31/12 23 h 30 UTC → janvier ; passages"
          + " à l'heure d'été et d'hiver), quel que soit le fuseau de la JVM")
  void parisMonth(String instant, String expected) {
    LegacyClock clock =
        new LegacyClock(
            Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), ZoneId.of("Europe/Paris"));
    YearMonth month = clock.month();
    assertThat(month).isEqualTo(YearMonth.parse(expected));
    DetectedContent text = DetectedContent.of("text/plain", Optional.empty());
    assertThat(StorageKeyFactory.create("a.txt", text, HEX, month, SLUGGER).key())
        .startsWith(expected.replace('-', '/') + "/");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-021 — partie aléatoire : 32 caractères hexadécimaux minuscules tirés de 16 octets"
          + " de SecureRandom")
  void randomHexFromSixteenBytes() {
    List<Integer> requested = new ArrayList<>();
    SecureRandom recording =
        new SecureRandom() {
          private static final long serialVersionUID = 1L;

          @Override
          public void nextBytes(byte[] bytes) {
            requested.add(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
              bytes[i] = (byte) (0xF0 + i);
            }
          }
        };
    String hex = new SecureRandomHex(recording).next();
    assertThat(requested).containsExactly(16);
    assertThat(hex).isEqualTo("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff");
    Set<String> drawn = new HashSet<>();
    SecureRandomHex real = new SecureRandomHex(new SecureRandom());
    for (int i = 0; i < 1000; i++) {
      String h = real.next();
      assertThat(h).matches("[0-9a-f]{32}");
      drawn.add(h);
    }
    assertThat(drawn).hasSize(1000);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-021 — propriété : 10 000 tirages (graine fixe) de noms, contenus, aléas et mois →"
          + " clé toujours conforme au motif, extension [a-z0-9]{0,10}, nom ≤ 255 points de code")
  void everyKeyMatchesPattern() {
    Random random = new Random(20261208L);
    String alphabet = "abcXYZ019 ._-/\\\0\t\n%&\"';:,éÉçßÆŒǄﬁ東京Москва🙂́ ";
    List<DetectedContent> contents =
        List.of(
            DetectedContent.of("text/plain", Optional.empty()),
            DetectedContent.of("application/pdf", Optional.empty()),
            DetectedContent.of("image/png", Optional.of(new ImageDimensions(4, 3, 3))),
            DetectedContent.of("image/jpeg", Optional.empty()),
            DetectedContent.of("text/html", Optional.empty()),
            DetectedContent.of("application/octet-stream", Optional.empty()));
    int[] codePoints = alphabet.codePoints().toArray();
    for (int i = 0; i < 10_000; i++) {
      StringBuilder name = new StringBuilder();
      int length = random.nextInt(i % 10 == 0 ? 320 : 40);
      for (int j = 0; j < length; j++) {
        name.appendCodePoint(codePoints[random.nextInt(codePoints.length)]);
      }
      StringBuilder hex = new StringBuilder();
      for (int j = 0; j < 32; j++) {
        hex.append(Character.forDigit(random.nextInt(16), 16));
      }
      YearMonth month = YearMonth.of(2000 + random.nextInt(100), 1 + random.nextInt(12));
      DetectedContent content = contents.get(random.nextInt(contents.size()));
      StorageKeyFactory.NewObject created =
          StorageKeyFactory.create(name.toString(), content, hex.toString(), month, SLUGGER);
      assertThat(KeyPattern.matches(created.key())).as("tirage %d : %s", i, name).isTrue();
      assertThat(created.ext()).matches("[a-z0-9]{0,10}");
      assertThat(created.name().codePointCount(0, created.name().length()))
          .isLessThanOrEqualTo(255);
    }
  }
}

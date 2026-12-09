package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Oracle;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-034 — O18 : {@code BinaryFileResponse::prepare()} de Symfony (vrai code, {@code
 * t1-local-range.json}) rejoué contre le pilote local : méthode ({@code GET}, {@code HEAD}) ×
 * {@code Range} (24 valeurs, dont plages multiples, invalides, hors limites, suffixe, unité
 * inconnue) × {@code If-Range} (absent, égal à {@code Last-Modified}, antérieur, ETag) sur un
 * fichier de 300 000 octets, et fichier vide. Statut, {@code Content-Range}, {@code
 * Content-Length}, {@code Accept-Ranges}, {@code Last-Modified}, {@code Content-Type}, {@code
 * Content-Disposition}, {@code Cache-Control}, octets (sha256 et longueur) : 0 écart. {@code
 * Content-Length} d'un 416 n'est pas comparé (Symfony laisse la taille complète, contrat {@code
 * LocalRangeNotSatisfiable}).
 */
class LocalRangeOracleIT extends T1WebTestBase {
  private static final String[] COMPARED = {
    "accept-ranges",
    "content-length",
    "content-range",
    "last-modified",
    "content-type",
    "content-disposition",
    "cache-control"
  };
  private static String mainKey;
  private static String emptyKey;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    T1Data.Store store = T1Data.local();
    mainKey = T1Data.key("photo.png");
    emptyKey = T1Data.key("photo.png");
    T1Data.attachment(9990, 9501, "photo.png", mainKey, 300000);
    T1Data.attachment(9991, 9501, "photo.png", emptyKey, 0);
    store.put(mainKey, T1Data.pattern(300000));
    store.put(emptyKey, new byte[0]);
  }

  static Stream<Arguments> cases() {
    List<Arguments> out = new ArrayList<>();
    for (JsonNode r : T1Oracle.results("t1-local-range.json")) {
      String label =
          r.get("file").asString()
              + " "
              + r.get("method").asString()
              + " range="
              + (r.get("range").isNull() ? "-" : r.get("range").asString())
              + " if-range="
              + (r.get("ifRange").isNull() ? "-" : r.get("ifRange").asString());
      out.add(Arguments.of(label, r));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-ATTACH-034 — O18 : réponse locale identique à BinaryFileResponse::prepare()")
  void sameAsSymfony(String label, JsonNode oracle) throws Exception {
    boolean empty = "empty".equals(oracle.get("file").asString());
    List<String> headers = new ArrayList<>();
    if (!oracle.get("range").isNull()) {
      headers.add("Range: " + oracle.get("range").asString());
    }
    if (!oracle.get("ifRange").isNull()) {
      String v = oracle.get("ifRange").asString();
      headers.add("If-Range: " + ("@LAST_MODIFIED".equals(v) ? T1Data.LAST_MODIFIED : v));
    }
    Response r =
        com.taskora.attachment.support.RawHttp.send(
            port,
            oracle.get("method").asString(),
            upload(empty ? emptyKey : mainKey),
            headers.toArray(String[]::new));
    JsonNode expected = PhpOracle.value(oracle);
    assertThat(r.status()).as(label).isEqualTo(expected.get("status").asInt());
    JsonNode h = expected.get("headers");
    for (String name : COMPARED) {
      if ("content-length".equals(name) && r.status() == 416) {
        continue;
      }
      if (h.has(name)) {
        assertThat(r.header(name)).as("%s : %s", label, name).isEqualTo(h.get(name).asString());
      } else {
        assertThat(r.header(name)).as("%s : %s absent", label, name).isNull();
      }
    }
    assertThat(r.header("ETag")).as(label).isNull();
    assertThat(r.body()).as(label).hasSize(expected.get("bodyLength").asInt());
    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(r.body()));
    assertThat(sha).as(label).isEqualTo(expected.get("bodySha256").asString());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — O18 : le jeu G est complet (au moins 120 combinaisons) et couvre 206, 416, 200")
  void oracleCoversTheMatrix() {
    List<JsonNode> results = T1Oracle.results("t1-local-range.json");
    assertThat(results).hasSizeGreaterThanOrEqualTo(120);
    assertThat(results.stream().map(r -> PhpOracle.value(r).get("status").asInt()).distinct())
        .contains(200, 206, 416);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — les octets d'une plage sont ceux du fichier à cet endroit (contenu"
          + " déterministe), pas seulement la bonne longueur")
  void rangeBytesAreTheFileBytes() {
    Response r = get(upload(mainKey), "Range: bytes=1000-1099");
    assertThat(r.status()).isEqualTo(206);
    byte[] expected = java.util.Arrays.copyOfRange(T1Data.pattern(300000), 1000, 1100);
    assertThat(r.body()).isEqualTo(expected);
    assertThat(r.header("Content-Range")).isEqualTo("bytes 1000-1099/300000");
    assertThat(new String(r.body(), StandardCharsets.ISO_8859_1)).hasSize(100);
  }
}

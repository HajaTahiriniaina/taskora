package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-007 (important), 015, 036 — la garde {@code KeyPattern} de {@code /uploads/<clé>}
 * rejouée sur le jeu U d'O1/O2 ({@code t0-route-match.json}, chemins bruts encodés) : toute clé
 * hors motif (traversées brutes et encodées, {@code //}, {@code %0A}, hexadécimal en majuscules,
 * nom de 121 caractères, listages, {@code .htaccess}…) → 404 HTML de Symfony octet pour octet, <b>0
 * requête SQL, 0 appel au stockage</b> ; les clés valides (dont {@code %2F} décodé) sont servies
 * après une requête de nom ; toute méthode autre que GET/HEAD → 404 HTML ; jamais une page 400 ou
 * 500 de Spring ou de Tomcat.
 */
class UploadPathSecurityIT extends T1WebTestBase {
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() throws IOException {
    T1Data.accessWorld();
    T1Data.Store store = T1Data.local();
    for (JsonNode r : PhpOracle.results("t0-route-match.json")) {
      if (r.get("show").asBoolean()) {
        store.put(
            PhpOracle.str(PhpOracle.value(r).get("key")),
            "contenu".getBytes(StandardCharsets.US_ASCII));
      }
    }
    // Un fichier existe sous un nom proche d'une traversée : il ne doit jamais être atteint.
    Path root = LOCAL_DIR;
    Files.writeString(root.resolve("secret-racine.txt"), "secret-racine");
  }

  private static boolean inZone(JsonNode r) {
    return PhpOracle.str(r.get("input")).startsWith("/uploads/");
  }

  static Stream<Arguments> rejected() {
    return PhpOracle.results("t0-route-match.json").stream()
        // %00 : refusé par nginx lui-même (400 des deux côtés), comparé à travers web seulement
        // (T1WebPathCompatTest), jamais en direct (A-ATT-13 point 1).
        .filter(r ->
            !r.get("show").asBoolean()
                && inZone(r)
                && !PhpOracle.str(r.get("input")).contains("%00"))
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")).replace("\u007f", "<DEL>")));
  }

  static Stream<Arguments> served() {
    return PhpOracle.results("t0-route-match.json").stream()
        .filter(r -> r.get("show").asBoolean())
        .map(r -> Arguments.of(PhpOracle.str(r.get("input"))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rejected")
  @DisplayName(
      "SC-ATTACH-007 — clé hors motif (jeu U, O2) : 404 HTML exact, 0 requête SQL, 0 appel au"
          + " stockage")
  void rejectedKeys(String path) {
    T1Instrumentation.reset();
    Response r = get(path);
    T1Assert.assertHtml404(r);
    assertThat(T1Instrumentation.sqlCount()).as("SQL pour %s", path).isZero();
    assertThat(T1Instrumentation.storageCalls()).as("stockage pour %s", path).isEmpty();
    assertThat(r.text())
        .doesNotContain("Whitelabel")
        .doesNotContain("Apache Tomcat")
        .doesNotContain("HTTP Status");
  }

  @ParameterizedTest(name = "HEAD {0}")
  @MethodSource("rejected")
  @DisplayName("SC-ATTACH-007 — HEAD d'une clé hors motif : mêmes en-têtes, sans corps, 0 SQL")
  void rejectedKeysHead(String path) {
    T1Instrumentation.reset();
    T1Assert.assertErrorPage(head(path), 404, "error-404.html", true);
    assertThat(T1Instrumentation.sqlCount()).isZero();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("served")
  @DisplayName(
      "SC-ATTACH-007 — clé valide du jeu U (dont %2F décodé, %78 décodé) : servie après une seule"
          + " requête de nom")
  void validKeysServed(String path) {
    T1Instrumentation.reset();
    Response r = get(path);
    assertThat(r.status()).as(path).isEqualTo(200);
    assertThat(T1Instrumentation.sqlCount()).as(path).isEqualTo(1);
    assertThat(T1Instrumentation.storageCalls()).as(path).containsExactly("deliveryFor");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/uploads/",
        "/uploads/2026/",
        "/uploads/2026/12/",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef/",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef",
        "/uploads/.htaccess",
        "/uploads/index.html",
        "/uploads/%2e%2e%2f%2e%2e%2fsecret-racine.txt",
        "/uploads/%252e%252e/secret-racine.txt",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef/%2e%2e%2f%2e%2e%2f%2e%2e%2fsecret-racine.txt",
        "/uploads/2026//12/0123456789abcdef0123456789abcdef/x.pdf",
        "/uploads//2026/12/0123456789abcdef0123456789abcdef/x.pdf",
        "/uploads/2026/12/0123456789ABCDEF0123456789ABCDEF/x.pdf",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef/x.pdf%0A",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef.png%0a",
        "/uploads/2026/12/0123456789abcdef0123456789abcdef/x.pdf/"
      })
  @DisplayName("SC-ATTACH-007 — listages, traversées et variantes : 404 HTML, 0 SQL, 0 stockage")
  void extraRejected(String path) {
    T1Instrumentation.reset();
    T1Assert.assertHtml404(get(path));
    assertThat(T1Instrumentation.sqlCount()).isZero();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — chaîne de requête hors chemin : la clé reste valide, une seule requête de nom,"
          + " la requête n'altère pas la clé")
  void queryStringDoesNotAlterKey() {
    String key = "2026/12/" + HEX + "/x.pdf";
    T1Data.local().put(key, "x".getBytes(StandardCharsets.US_ASCII));
    T1Instrumentation.reset();
    Response r = get("/uploads/" + key + "?download=1&../../x");
    assertThat(r.status()).isEqualTo(200);
    assertThat(T1Instrumentation.sqlCount()).isEqualTo(1);
    assertThat(T1Instrumentation.storageCalls()).containsExactly("deliveryFor");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — nom de 120 caractères : valide ; de 121 caractères : 404 HTML sans SQL ni"
          + " stockage")
  void nameLengthLimit() {
    String ok = "a".repeat(120);
    String tooLong = "a".repeat(121);
    T1Data.local().put("2026/12/" + HEX + "/" + ok, "x".getBytes(StandardCharsets.US_ASCII));
    T1Instrumentation.reset();
    assertThat(get("/uploads/2026/12/" + HEX + "/" + ok).status()).isEqualTo(200);
    T1Instrumentation.reset();
    T1Assert.assertHtml404(get("/uploads/2026/12/" + HEX + "/" + tooLong));
    assertThat(T1Instrumentation.sqlCount()).isZero();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — octets non ASCII bruts dans la cible (UTF-8 non encodé) : 404 HTML, jamais"
          + " une page 400 de Tomcat")
  void rawNonAsciiBytes() {
    byte[] target = ("/uploads/2026/12/" + HEX + "/é東.pdf").getBytes(StandardCharsets.UTF_8);
    T1Instrumentation.reset();
    Response r = RawHttp.send(port, "GET", target);
    T1Assert.assertHtml404(r);
    assertThat(T1Instrumentation.sqlCount()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE", "PROPFIND"})
  @DisplayName(
      "SC-ATTACH-007 — méthode autre que GET/HEAD sur une clé valide : 404 HTML (jamais 405), 0 SQL,"
          + " 0 appel au stockage")
  void otherMethods(String method) {
    String key = "2026/12/" + HEX + "/x.pdf";
    T1Data.local().put(key, "x".getBytes(StandardCharsets.US_ASCII));
    T1Instrumentation.reset();
    Response r = RawHttp.send(port, method, "/uploads/" + key, "Content-Length: 0");
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.header("Allow")).isNull();
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(T1Instrumentation.sqlCount()).isZero();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    if (!"TRACE".equals(method)) {
      assertThat(r.body()).isEqualTo(T1Assert.reference("error-404.html"));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — aucune page d'erreur de Spring ni de Tomcat : sur des chemins hostiles bien"
          + " formés, le corps est toujours la page 404 de référence (aucune trace, aucun message)")
  void neverFrameworkErrorPage() {
    List<String> hostile =
        List.of(
            "/uploads/..",
            "/uploads/.",
            "/uploads/;",
            "/uploads/;x=1/2026/12/" + HEX + "/x.pdf",
            "/uploads/\\..\\..\\x",
            "/uploads/2026/12/" + HEX + "/x.pdf%2F..%2F..",
            "/uploads/?",
            "/uploads/*",
            "/uploads/%2e",
            "/uploads/%2e%2e",
            "/uploads/%2E%2E%2F",
            "/uploads/..;/..;/x",
            "/uploads/2026/12/" + HEX + "/" + "x".repeat(300));
    for (String path : hostile) {
      Response r = get(path);
      assertThat(r.status()).as(path).isIn(404);
      assertThat(r.body()).as(path).isEqualTo(T1Assert.reference("error-404.html"));
    }
  }
}

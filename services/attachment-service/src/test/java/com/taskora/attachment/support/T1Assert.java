package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Assertions communes des tests de T1 : pages d'erreur HTML octet pour octet (références du
 * contrat), en-têtes autorisés (aucun en-tête hors contrat hors transport), URL présignées
 * décodées, gabarit des redirections.
 */
public final class T1Assert {
  /** En-têtes de transport, hors comparaison du miroir (contrat, {@code x-tranches.T1.mirror}). */
  public static final Set<String> TRANSPORT =
      Set.of(
          "date",
          "server",
          "x-powered-by",
          "vary",
          "connection",
          "keep-alive",
          "transfer-encoding",
          "content-encoding",
          "x-taskora-backend");

  private T1Assert() {}

  /** Octets d'une page de référence ({@code src/test/resources/t1/<name>}). */
  public static byte[] reference(String name) {
    try (InputStream in = T1Assert.class.getResourceAsStream("/t1/" + name)) {
      assertThat(in).as("référence t1/%s", name).isNotNull();
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * {@code Content-Type} sans les espaces autour de {@code ;} (forme de Tomcat acceptée, DV-14) ;
   * casse exacte.
   */
  public static String normalizedContentType(String value) {
    return value == null ? null : value.replaceAll("[ \t]*;[ \t]*", ";");
  }

  /** {@code htmlspecialchars($s, ENT_QUOTES, 'UTF-8')}. */
  public static String htmlEscape(String s) {
    return s.replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("'", "&#039;")
        .replace("<", "&lt;")
        .replace(">", "&gt;");
  }

  /** Aucun en-tête en dehors de ceux du contrat et du transport. */
  public static void assertOnlyHeaders(RawHttp.Response r, String... contractual) {
    Set<String> allowed = new java.util.HashSet<>(TRANSPORT);
    allowed.add("content-length");
    for (String h : contractual) {
      allowed.add(h.toLowerCase(Locale.ROOT));
    }
    assertThat(r.names()).as("en-têtes hors contrat").allMatch(allowed::contains);
  }

  /** Page d'erreur de Symfony : statut, octets exacts, en-têtes exacts, aucun {@code nosniff}. */
  public static void assertErrorPage(RawHttp.Response r, int status, String file, boolean head) {
    assertThat(r.status()).isEqualTo(status);
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(normalizedContentType(r.header("Content-Type")))
        .isEqualTo("text/html;charset=UTF-8");
    assertThat(r.header("X-Content-Type-Options")).as("pas de nosniff applicatif").isNull();
    assertOnlyHeaders(r, "cache-control", "content-type");
    if (head) {
      assertThat(r.body()).isEmpty();
    } else {
      assertThat(r.body()).isEqualTo(reference(file));
    }
  }

  /** 404 HTML de référence. */
  public static void assertHtml404(RawHttp.Response r) {
    assertErrorPage(r, 404, "error-404.html", false);
  }

  /** Paramètres décodés d'une URL présignée. */
  public static Map<String, String> query(URI uri) {
    Map<String, String> out = new LinkedHashMap<>();
    for (String pair : uri.getRawQuery().split("&")) {
      int eq = pair.indexOf('=');
      out.put(
          URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
          URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
    }
    return out;
  }

  /** Corps attendu d'une redirection vers {@code location}. */
  public static byte[] redirectBody(String location) {
    String template = new String(reference("redirect.html.tmpl"), StandardCharsets.UTF_8);
    return template.replace("{url}", htmlEscape(location)).getBytes(StandardCharsets.UTF_8);
  }
}

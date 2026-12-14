package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-006 (critique), 037 — pilote S3 avec {@code
 * AWS_S3_PUBLIC_URL=https://cdn.exemple.test/} : 301 vers {@code <URL publique sans /
 * final>/<préfixe><clé>} pour un contenu affichable non téléchargé ({@code max-age=86400, public},
 * aucun {@code Content-Disposition} calculé : un nom avec {@code /} répond 301) ; retour à la 302
 * présignée si {@code download=1} ou type non affichable.
 */
class S3PublicDeliveryIT extends T1WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9800);
  private static T1Data.Store store;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(true));
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    store = T1Data.s3();
  }

  private static String seed(String name, String keyTail) {
    String key = T1Data.key(keyTail);
    T1Data.attachment(IDS.incrementAndGet(), 9501, name, key, 4);
    store.put(key, "abcd".getBytes(StandardCharsets.US_ASCII));
    return key;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — image affichable : 301 vers l'URL publique + préfixe + clé, Cache-Control"
          + " max-age=86400, public, nosniff, text/html, aucun en-tête de plus")
  void publicRedirectHeaders() {
    String key = seed("photo.png", "photo.png");
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(301);
    assertThat(r.header("Location")).isEqualTo("https://cdn.exemple.test/pfx/" + key);
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=86400, public");
    assertThat(T1Assert.normalizedContentType(r.header("Content-Type")))
        .isEqualTo("text/html;charset=utf-8");
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
    T1Assert.assertOnlyHeaders(
        r, "cache-control", "content-type", "x-content-type-options", "location");
    assertThat(r.body()).isEqualTo(T1Assert.redirectBody("https://cdn.exemple.test/pfx/" + key));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — corps du 301 : octet pour octet le gabarit de redirect-301-exemple.html"
          + " (même forme, URL de l'exemple remplacée)")
  void publicRedirectBodyMatchesReference() {
    String key = seed("photo.png", "photo.png");
    String example =
        new String(T1Assert.reference("redirect-301-exemple.html"), StandardCharsets.UTF_8);
    String url = "https://cdn.exemple.test/pfx/2026/12/df4f17b824e84d71e3d68f6024279a25/photo.png";
    assertThat(example).contains(url);
    String expected = example.replace(url, "https://cdn.exemple.test/pfx/" + key);
    assertThat(get(upload(key)).text()).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-ATTACH-006 — PDF affichable : 301 publique aussi (comme Symfony)")
  void pdfIsPublic() {
    String key = seed("Rapport.pdf", "Rapport.pdf");
    assertThat(get(upload(key)).status()).isEqualTo(301);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — ?download=1 : retour à la 302 présignée (60 min), Cache-Control max-age=600,"
          + " private")
  void downloadFallsBackToPresigned() {
    String key = seed("photo.png", "photo.png");
    Response r = get(upload(key) + "?download=1");
    assertThat(r.status()).isEqualTo(302);
    assertThat(r.header("Location")).startsWith(S3Mock.endpoint() + "/" + T1Data.BUCKET + "/pfx/");
    assertThat(T1Assert.query(java.net.URI.create(r.header("Location"))))
        .containsEntry("X-Amz-Expires", "3600")
        .containsEntry("response-content-disposition", "attachment; filename=photo.png");
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=600, private");
  }

  @Test
  @DisplayName("SC-ATTACH-006 — type non affichable (SVG, CSV) : 302 présignée, jamais 301")
  void nonDisplayableIsPresigned() {
    for (String name : new String[] {"logo.svg", "donnees.csv", "page.html"}) {
      String key = seed(name, name);
      Response r = get(upload(key));
      assertThat(r.status()).as(name).isEqualTo(302);
      assertThat(T1Assert.query(java.net.URI.create(r.header("Location"))))
          .containsEntry("response-content-type", "application/octet-stream");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — nom « a/b.pdf » : 301 en mode public (aucun Content-Disposition calculé),"
          + " alors que la 302 répond 500 (AF31)")
  void slashInNameStill301() {
    String key = seed("a/b.pdf", "x.pdf");
    assertThat(get(upload(key)).status()).isEqualTo(301);
    T1Assert.assertErrorPage(get(upload(key) + "?download=1"), 500, "error-500.html", false);
  }

  @Test
  @DisplayName("SC-ATTACH-006 — HEAD : même 301, mêmes en-têtes, sans corps")
  void headLikeGet() {
    String key = seed("photo.png", "photo.png");
    Response get = get(upload(key));
    Response head = head(upload(key));
    assertThat(head.status()).isEqualTo(301);
    assertThat(head.body()).isEmpty();
    assertThat(head.header("Location")).isEqualTo(get.header("Location"));
    assertThat(head.header("Cache-Control")).isEqualTo("max-age=86400, public");
  }

  @Test
  @DisplayName("SC-ATTACH-041 — 301 sans contrôle d'existence : objet absent, 301 quand même")
  void absentObjectStill301() {
    String key = T1Data.key("absent.png");
    T1Instrumentation.reset();
    assertThat(get(upload(key)).status()).isEqualTo(301);
    assertThat(T1Instrumentation.storageCalls()).containsExactly("deliveryFor");
  }

  @Test
  @DisplayName("SC-ATTACH-006 — ?download=abc : 400 HTML avant toute redirection")
  void invalidDownload() {
    String key = seed("photo.png", "photo.png");
    T1Assert.assertErrorPage(get(upload(key) + "?download=abc"), 400, "error-400.html", false);
  }
}

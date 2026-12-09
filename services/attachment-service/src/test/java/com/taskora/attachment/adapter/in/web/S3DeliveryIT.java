package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-006 (critique), 037, 041 — {@code GET|HEAD /uploads/<clé>} avec le pilote S3 (s3mock,
 * préfixe {@code pfx/}, {@code AWS_S3_PUBLIC_URL} absente) : 302 présignée de 60 minutes sans
 * contrôle d'existence, en-têtes exacts du contrat (aucun en-tête de plus), {@code Location}
 * décodée sans signature, corps = gabarit de {@code RedirectResponse} avec l'URL échappée, réponse
 * de S3 à l'URL (disposition et type demandés), retour des erreurs HTML de Symfony.
 */
class S3DeliveryIT extends T1WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9700);
  private static T1Data.Store store;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, s3Driver(false));
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    store = T1Data.s3();
  }

  /** Crée la ligne et l'objet ; rend la clé. */
  private static String seed(String name, String keyTail, byte[] content) {
    String key = T1Data.key(keyTail);
    T1Data.attachment(IDS.incrementAndGet(), 9501, name, key, content.length);
    store.put(key, content);
    return key;
  }

  private static final byte[] PDF = "%PDF-1.4 factice".getBytes(StandardCharsets.US_ASCII);

  @Test
  @DisplayName(
      "SC-ATTACH-006 — PDF « Échéancier été.pdf » : 302, en-têtes exacts (Cache-Control"
          + " max-age=600, private ; text/html ; nosniff), aucun en-tête hors contrat")
  void redirectHeaders() {
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", PDF);
    T1Instrumentation.reset();
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(302);
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=600, private");
    assertThat(T1Assert.normalizedContentType(r.header("Content-Type")))
        .isEqualTo("text/html;charset=utf-8");
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(r.header("Location")).isNotBlank();
    T1Assert.assertOnlyHeaders(
        r, "cache-control", "content-type", "x-content-type-options", "location");
    assertThat(r.all("Location")).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — Location : adressage par chemin <endpoint>/<bucket>/pfx/<clé>, disposition"
          + " inline avec repli ASCII et filename*, type application/pdf, 60 min, host signé")
  void presignedLocationDecoded() {
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", PDF);
    URI location = URI.create(get(upload(key)).header("Location"));
    assertThat(location.getScheme() + "://" + location.getAuthority()).isEqualTo(S3Mock.endpoint());
    assertThat(location.getRawPath()).isEqualTo("/" + T1Data.BUCKET + "/" + T1Data.PREFIX + key);
    Map<String, String> q = T1Assert.query(location);
    assertThat(q)
        .containsEntry(
            "response-content-disposition",
            "inline; filename=Echeancier-ete.pdf;"
                + " filename*=utf-8''%C3%89ch%C3%A9ancier%20%C3%A9t%C3%A9.pdf")
        .containsEntry("response-content-type", "application/pdf")
        .containsEntry("X-Amz-Algorithm", "AWS4-HMAC-SHA256")
        .containsEntry("X-Amz-Expires", "3600")
        .containsEntry("X-Amz-SignedHeaders", "host")
        .containsKeys("X-Amz-Signature", "X-Amz-Date", "X-Amz-Credential");
    assertThat(q.keySet())
        .as("aucun paramètre hors contrat")
        .isSubsetOf(
            Set.of(
                "response-content-disposition",
                "response-content-type",
                "X-Amz-Algorithm",
                "X-Amz-Credential",
                "X-Amz-Date",
                "X-Amz-Expires",
                "X-Amz-SignedHeaders",
                "X-Amz-Signature",
                "X-Amz-Content-Sha256",
                "X-Amz-Security-Token"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — corps de la redirection : gabarit de RedirectResponse avec l'URL échappée"
          + " (& devient &amp;), octet pour octet")
  void redirectBodyIsTemplate() {
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", PDF);
    Response r = get(upload(key));
    String location = r.header("Location");
    assertThat(location).contains("&");
    assertThat(r.body()).isEqualTo(T1Assert.redirectBody(location));
    assertThat(r.text()).contains("&amp;").doesNotContain("&response-content-type");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — la réponse de S3 à l'URL présignée porte Content-Disposition et Content-Type"
          + " demandés et les octets de l'objet")
  void s3AnswersWithRequestedHeaders() throws Exception {
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", PDF);
    URI location = URI.create(get(upload(key)).header("Location"));
    HttpResponse<byte[]> s3 =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(location).build(), HttpResponse.BodyHandlers.ofByteArray());
    assertThat(s3.statusCode()).isEqualTo(200);
    assertThat(s3.headers().firstValue("Content-Disposition"))
        .contains(
            "inline; filename=Echeancier-ete.pdf;"
                + " filename*=utf-8''%C3%89ch%C3%A9ancier%20%C3%A9t%C3%A9.pdf");
    assertThat(s3.headers().firstValue("Content-Type")).contains("application/pdf");
    assertThat(s3.body()).isEqualTo(PDF);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — ?download=1 : 302 présignée avec disposition attachment (même nom, même"
          + " type)")
  void downloadForcesAttachment() {
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", PDF);
    Response r = get(upload(key) + "?download=1");
    assertThat(r.status()).isEqualTo(302);
    Map<String, String> q = T1Assert.query(URI.create(r.header("Location")));
    assertThat(q.get("response-content-disposition"))
        .startsWith("attachment; filename=Echeancier-ete.pdf;");
    assertThat(q).containsEntry("response-content-type", "application/pdf");
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=600, private");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — type non affichable (SVG) : 302 avec attachment et application/octet-stream,"
          + " jamais image/svg+xml")
  void svgIsAlwaysDownloaded() {
    String key = seed("logo.svg", "logo.svg", "<svg/>".getBytes(StandardCharsets.UTF_8));
    Map<String, String> q = T1Assert.query(URI.create(get(upload(key)).header("Location")));
    assertThat(q.get("response-content-disposition")).isEqualTo("attachment; filename=logo.svg");
    assertThat(q).containsEntry("response-content-type", "application/octet-stream");
  }

  @Test
  @DisplayName("SC-ATTACH-006 — image : 302 avec inline et le type de l'extension de la clé")
  void imageIsInline() {
    String key = seed("photo.png", "photo.png", new byte[] {1, 2, 3});
    Map<String, String> q = T1Assert.query(URI.create(get(upload(key)).header("Location")));
    assertThat(q.get("response-content-disposition")).isEqualTo("inline; filename=photo.png");
    assertThat(q).containsEntry("response-content-type", "image/png");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — HEAD : mêmes statut et en-têtes que GET (Location comparée sans signature),"
          + " sans corps")
  void headLikeGet() {
    String key = seed("photo.png", "photo.png", new byte[] {1, 2, 3});
    Response get = get(upload(key));
    Response head = head(upload(key));
    assertThat(head.status()).isEqualTo(302);
    assertThat(head.body()).isEmpty();
    for (String h : new String[] {"Cache-Control", "Content-Type", "X-Content-Type-Options"}) {
      assertThat(head.header(h)).as(h).isEqualTo(get.header(h));
    }
    Map<String, String> g = T1Assert.query(URI.create(get.header("Location")));
    Map<String, String> h = T1Assert.query(URI.create(head.header("Location")));
    for (String k :
        new String[] {"response-content-disposition", "response-content-type", "X-Amz-Expires"}) {
      assertThat(h.get(k)).as(k).isEqualTo(g.get(k));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — /uploads en S3 : 302 sans contrôle d'existence (objet absent : 302, parité"
          + " AF18), le stockage n'est appelé que pour présigner (aucune lecture)")
  void noExistenceCheck() {
    String key = T1Data.key("absent.pdf");
    T1Instrumentation.reset();
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(302);
    assertThat(T1Instrumentation.storageCalls()).containsExactly("deliveryFor");
    assertThat(T1Instrumentation.sqlCount()).as("une requête de nom").isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — ?download=abc : 400 HTML de Symfony (997 octets), avant tout appel au"
          + " stockage")
  void invalidDownloadIs400Html() {
    String key = seed("photo.png", "photo.png", new byte[] {1});
    T1Instrumentation.reset();
    T1Assert.assertErrorPage(get(upload(key) + "?download=abc"), 400, "error-400.html", false);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    T1Assert.assertErrorPage(head(upload(key) + "?download=abc"), 400, "error-400.html", true);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — pièce jointe renommée « a/b.pdf » : 500 HTML de Symfony (1017 octets) en 302"
          + " (parité AF31), jamais de détail du nom")
  void slashInNameIs500() {
    String key = seed("a/b.pdf", "x.pdf", PDF);
    Response r = get(upload(key));
    T1Assert.assertErrorPage(r, 500, "error-500.html", false);
    assertThat(r.text()).doesNotContain("a/b.pdf");
    T1Assert.assertErrorPage(head(upload(key)), 500, "error-500.html", true);
    String backslash = seed("a\\b.pdf", "y.pdf", PDF);
    T1Assert.assertErrorPage(get(upload(backslash)), 500, "error-500.html", false);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — méthodes autres que GET/HEAD sur une clé valide : 404 HTML (jamais 405),"
          + " aucun appel SQL ni au stockage")
  void otherMethodsAre404() {
    String key = seed("photo.png", "photo.png", new byte[] {1});
    for (String method : new String[] {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"}) {
      T1Instrumentation.reset();
      Response r = RawHttp.send(port, method, upload(key), "Content-Length: 0");
      T1Assert.assertErrorPage(r, 404, "error-404.html", false);
      assertThat(T1Instrumentation.sqlCount()).as(method).isZero();
      assertThat(T1Instrumentation.storageCalls()).as(method).isEmpty();
    }
  }
}

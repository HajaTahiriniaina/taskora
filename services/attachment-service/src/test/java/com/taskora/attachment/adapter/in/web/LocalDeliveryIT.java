package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-034 (critique) — {@code GET|HEAD /uploads/<clé>} avec le pilote local : {@code
 * BinaryFileResponse} d'{@code UploadController} (D-ATT-13 = b, DV-10) : en-têtes exacts (type
 * forcé, {@code Content-Disposition} avec repli ASCII et {@code filename*}, {@code Cache-Control:
 * max-age=2592000, private}, {@code Last-Modified}, {@code Accept-Ranges}, {@code nosniff}), ni
 * {@code ETag} ni 304, objet absent → 404 HTML, lien symbolique hors de la racine → 404 HTML
 * (DV-9), fichier de 100 Mio en flux ({@code @Tag("volume")}). La table {@code Range} est dans
 * {@code LocalRangeOracleIT}.
 */
class LocalDeliveryIT extends T1WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9900);
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2, 3, 4};
  private static T1Data.Store store;

  @TempDir Path outside;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    store = T1Data.local();
  }

  private static String seed(
      String name, String keyTail, byte[] content, String thumbKey, String previewKey) {
    String key = T1Data.key(keyTail);
    T1Data.attachment(IDS.incrementAndGet(), 9501, name, key, content.length, thumbKey, previewKey);
    store.put(key, content);
    return key;
  }

  private static String seed(String name, String keyTail, byte[] content) {
    return seed(name, keyTail, content, null, null);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — image : 200, exactement Accept-Ranges, Cache-Control (max-age=2592000,"
          + " private), Content-Disposition inline, Content-Length, Content-Type image/png,"
          + " Last-Modified du fichier, nosniff ; ni ETag ni autre en-tête")
  void imageHeaders() {
    String key = seed("photo.png", "photo.png", PNG);
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Accept-Ranges")).isEqualTo("bytes");
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=2592000, private");
    assertThat(r.header("Content-Disposition")).isEqualTo("inline; filename=photo.png");
    assertThat(r.header("Content-Length")).isEqualTo(String.valueOf(PNG.length));
    assertThat(r.header("Content-Type")).isEqualTo("image/png");
    assertThat(r.header("Last-Modified")).isEqualTo(T1Data.LAST_MODIFIED);
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(r.header("ETag")).isNull();
    T1Assert.assertOnlyHeaders(
        r,
        "accept-ranges",
        "cache-control",
        "content-disposition",
        "content-length",
        "content-type",
        "last-modified",
        "x-content-type-options");
    assertThat(r.body()).isEqualTo(PNG);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — PDF « Échéancier été.pdf » : inline avec repli ASCII et filename*,"
          + " application/pdf ; ?download=1 : attachment")
  void pdfWithAccents() {
    byte[] pdf = "%PDF-1.4 factice".getBytes(StandardCharsets.US_ASCII);
    String key = seed("Échéancier été.pdf", "Echeancier-ete.pdf", pdf);
    String name =
        "filename=Echeancier-ete.pdf; filename*=utf-8''%C3%89ch%C3%A9ancier%20%C3%A9t%C3%A9.pdf";
    Response inline = get(upload(key));
    assertThat(inline.header("Content-Disposition")).isEqualTo("inline; " + name);
    assertThat(inline.header("Content-Type")).isEqualTo("application/pdf");
    Response attachment = get(upload(key) + "?download=1");
    assertThat(attachment.header("Content-Disposition")).isEqualTo("attachment; " + name);
    assertThat(attachment.header("Content-Type")).isEqualTo("application/pdf");
    assertThat(attachment.body()).isEqualTo(pdf);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — CSV, SVG, HTML : jamais affichés (attachment, application/octet-stream) ;"
          + " MP4 : inline video/mp4")
  void typesAreForced() {
    String csv = seed("donnees.csv", "donnees.csv", "a;b\n1;2\n".getBytes(StandardCharsets.UTF_8));
    Response c = get(upload(csv));
    assertThat(c.header("Content-Disposition")).isEqualTo("attachment; filename=donnees.csv");
    assertThat(c.header("Content-Type")).isEqualTo("application/octet-stream");
    for (String name : new String[] {"logo.svg", "page.html"}) {
      Response r = get(upload(seed(name, name, "<x/>".getBytes(StandardCharsets.UTF_8))));
      assertThat(r.header("Content-Disposition")).isEqualTo("attachment; filename=" + name);
      assertThat(r.header("Content-Type")).isEqualTo("application/octet-stream");
    }
    Response mp4 =
        get(upload(seed("film.mp4", "film.mp4", new byte[] {0, 0, 0, 8, 'f', 't', 'y', 'p'})));
    assertThat(mp4.header("Content-Disposition")).isEqualTo("inline; filename=film.mp4");
    assertThat(mp4.header("Content-Type")).isEqualTo("video/mp4");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — le type est forcé, jamais deviné : du HTML nommé .pdf est servi en"
          + " application/pdf (et nosniff)")
  void typeNeverSniffed() {
    String key =
        seed(
            "faux.pdf",
            "faux.pdf",
            "<html><script>1</script></html>".getBytes(StandardCharsets.UTF_8));
    Response r = get(upload(key));
    assertThat(r.header("Content-Type")).isEqualTo("application/pdf");
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — miniature et aperçu : nom de la ligne d'origine (grande-image.webp avec"
          + " filename*, Rapport.pdf) et type de l'extension de la clé demandée")
  void thumbnailAndPreview() {
    String thumb = T1Data.key("thumb.webp");
    String preview = T1Data.key("apercu.pdf");
    seed("grande image.png", "grande-image.png", PNG, thumb, null);
    seed("Rapport.docx", "Rapport.docx", new byte[] {1}, null, preview);
    store.put(thumb, new byte[] {'R', 'I', 'F', 'F'});
    store.put(preview, "%PDF-1.4 apercu".getBytes(StandardCharsets.US_ASCII));
    Response t = get(upload(thumb));
    assertThat(t.header("Content-Disposition"))
        .isEqualTo("inline; filename=grande-image.webp; filename*=utf-8''grande%20image.webp");
    assertThat(t.header("Content-Type")).isEqualTo("image/webp");
    Response p = get(upload(preview));
    assertThat(p.header("Content-Disposition")).isEqualTo("inline; filename=Rapport.pdf");
    assertThat(p.header("Content-Type")).isEqualTo("application/pdf");
  }

  @Test
  @DisplayName("SC-ATTACH-034 — ancienne clé d'image (AAAA/MM/<hex>.png) : nom de la ligne")
  void legacyKey() {
    String key = T1Data.legacyKey("png");
    T1Data.attachment(IDS.incrementAndGet(), 9501, "ancienne.png", key, PNG.length);
    store.put(key, PNG);
    assertThat(get(upload(key)).header("Content-Disposition"))
        .isEqualTo("inline; filename=ancienne.png");
  }

  @Test
  @DisplayName("SC-ATTACH-035 — clé sans ligne : nom = basename de la clé")
  void noRowUsesBasename() {
    String key = T1Data.key("orphelin.png");
    store.put(key, PNG);
    assertThat(get(upload(key)).header("Content-Disposition"))
        .isEqualTo("inline; filename=orphelin.png");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — If-Modified-Since et If-None-Match ignorés : 200 complet, jamais 304, aucun"
          + " ETag")
  void conditionalsIgnored() {
    String key = seed("photo.png", "photo.png", PNG);
    for (String header :
        new String[] {
          "If-Modified-Since: " + T1Data.LAST_MODIFIED,
          "If-Modified-Since: Fri, 01 Jan 2100 00:00:00 GMT",
          "If-None-Match: \"abc\"",
          "If-None-Match: *"
        }) {
      Response r = get(upload(key), header);
      assertThat(r.status()).as(header).isEqualTo(200);
      assertThat(r.body()).as(header).isEqualTo(PNG);
      assertThat(r.header("ETag")).as(header).isNull();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — HEAD : mêmes en-têtes que GET (Content-Length = taille complète), sans"
          + " corps ; Range ignoré en HEAD")
  void headIgnoresRange() {
    String key = seed("photo.png", "photo.png", PNG);
    Response get = get(upload(key));
    for (String range : new String[] {null, "Range: bytes=0-3", "Range: bytes=400000-500000"}) {
      Response head = range == null ? head(upload(key)) : head(upload(key), range);
      assertThat(head.status()).as(range).isEqualTo(200);
      assertThat(head.body()).isEmpty();
      for (String h :
          new String[] {
            "Accept-Ranges",
            "Cache-Control",
            "Content-Disposition",
            "Content-Length",
            "Content-Type",
            "Last-Modified",
            "X-Content-Type-Options"
          }) {
        assertThat(head.header(h)).as("%s %s", range, h).isEqualTo(get.header(h));
      }
      assertThat(head.header("Content-Range")).isNull();
    }
  }

  @Test
  @DisplayName("SC-ATTACH-034 — fichier vide : 200, Content-Length 0")
  void emptyFile() {
    String key = seed("vide.png", "vide.png", new byte[0]);
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Length")).isEqualTo("0");
    assertThat(r.body()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — fichier absent : 404 HTML de Symfony (993 octets), après une seule requête"
          + " de nom ; HEAD identique sans corps")
  void absentFile() {
    String key = T1Data.key("absent.pdf");
    T1Instrumentation.reset();
    T1Assert.assertHtml404(get(upload(key)));
    assertThat(T1Instrumentation.sqlCount()).isEqualTo(1);
    T1Assert.assertErrorPage(head(upload(key)), 404, "error-404.html", true);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — fichier de casse différente de celui du disque : absent (404 HTML), comme"
          + " Symfony sur un système de fichiers sensible à la casse")
  void differentCaseFileAbsent() {
    String key = seed("Echeancier.pdf", "Echeancier.pdf", PNG);
    String other = key.replace("Echeancier.pdf", "echeancier.pdf");
    T1Assert.assertHtml404(get(upload(other)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — ?download=abc : 400 HTML (997 octets) avant toute lecture du fichier")
  void invalidDownload() {
    String key = seed("photo.png", "photo.png", PNG);
    T1Instrumentation.reset();
    T1Assert.assertErrorPage(get(upload(key) + "?download=abc"), 400, "error-400.html", false);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — nom « a/b.pdf » : 500 HTML (parité AF31) en pilote local ; aucun octet du"
          + " fichier n'est envoyé")
  void slashInNameIs500() {
    String key = seed("a/b.pdf", "x.pdf", "secret-contenu".getBytes(StandardCharsets.US_ASCII));
    Response r = get(upload(key));
    T1Assert.assertErrorPage(r, 500, "error-500.html", false);
    assertThat(r.text()).doesNotContain("secret-contenu");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — DV-9 : lien symbolique d'un fichier vers l'extérieur de la racine : 404 HTML,"
          + " le contenu extérieur n'est jamais servi (Symfony le suit : divergence de sécurité)")
  void symlinkFileOutsideRoot() throws IOException {
    Path secret = outside.resolve("secret.txt");
    Files.writeString(secret, "contenu-hors-racine");
    String key = T1Data.key("lien.pdf");
    T1Data.attachment(IDS.incrementAndGet(), 9501, "lien.pdf", key, 20);
    Path link = LOCAL_DIR.resolve(key);
    Files.createDirectories(link.getParent());
    Files.createSymbolicLink(link, secret);
    Response r = get(upload(key));
    T1Assert.assertHtml404(r);
    assertThat(r.text()).doesNotContain("contenu-hors-racine");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — DV-9 : dossier de la clé remplacé par un lien symbolique vers l'extérieur :"
          + " 404 HTML, jamais suivi")
  void symlinkDirectoryOutsideRoot() throws IOException {
    String key = T1Data.key("dans-dossier.pdf");
    Path target = outside.resolve("dossier");
    Files.createDirectories(target);
    Files.writeString(target.resolve("dans-dossier.pdf"), "contenu-hors-racine");
    Path hexDir = LOCAL_DIR.resolve(key).getParent();
    Files.createDirectories(hexDir.getParent());
    Files.createSymbolicLink(hexDir, target);
    Response r = get(upload(key));
    T1Assert.assertHtml404(r);
    assertThat(r.text()).doesNotContain("contenu-hors-racine");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — une clé dont le décodage contient « .. » ne sort jamais de la racine"
          + " (404 HTML, aucun accès au fichier extérieur)")
  void traversalNeverLeavesRoot() throws IOException {
    Files.writeString(outside.resolve("passwd"), "contenu-hors-racine");
    for (String target :
        new String[] {
          "/uploads/../../../../etc/passwd",
          "/uploads/%2e%2e/%2e%2e/etc/passwd",
          "/uploads/2026/12/0123456789abcdef0123456789abcdef/../../../../etc/passwd",
          "/uploads/2026/12/0123456789abcdef0123456789abcdef/..%2f..%2f..%2fetc%2fpasswd"
        }) {
      Response r = get(target);
      T1Assert.assertHtml404(r);
      assertThat(r.text()).doesNotContain("root:");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — fichier de 5 Mio (plus de 64 Kio, plusieurs blocs) : octets et empreinte"
          + " identiques à l'original")
  void multiBlockFile() throws Exception {
    byte[] data = T1Data.pattern(5 * 1024 * 1024 + 123);
    String key = seed("grosse.png", "grosse.png", data);
    RawHttp.Streamed s = RawHttp.stream(port, "GET", upload(key), 0);
    assertThat(s.status()).isEqualTo(200);
    assertThat(s.bytes()).isEqualTo(data.length);
    assertThat(s.complete()).isTrue();
    assertThat(s.sha256())
        .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)));
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-034 — centMio : fichier de 100 Mio lu en flux, Content-Length exact, empreinte"
          + " identique ; fin du fichier par Range")
  void centMio() throws Exception {
    long size = 100L * 1024 * 1024;
    Path big = Files.createTempFile("att-100mio-", ".bin");
    try {
      byte[] block = T1Data.pattern(1024 * 1024);
      try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw")) {
        f.setLength(size);
        for (int i = 0; i < 100; i += 17) {
          f.seek((long) i * block.length);
          f.write(block);
        }
        f.seek(size - block.length);
        f.write(block);
      }
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      try (var in = Files.newInputStream(big)) {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
          sha.update(buf, 0, n);
        }
      }
      String expected = HexFormat.of().formatHex(sha.digest());
      String key = T1Data.key("gros.mp4");
      T1Data.attachment(IDS.incrementAndGet(), 9501, "gros.mp4", key, size);
      store.putFile(key, big);

      RawHttp.Streamed s = RawHttp.stream(port, "GET", upload(key), 0);
      assertThat(s.status()).isEqualTo(200);
      assertThat(s.header("Content-Length")).isEqualTo(String.valueOf(size));
      assertThat(s.bytes()).isEqualTo(size);
      assertThat(s.complete()).isTrue();
      assertThat(s.sha256()).isEqualTo(expected);

      RawHttp.Response tail = get(upload(key), "Range: bytes=-100");
      assertThat(tail.status()).isEqualTo(206);
      assertThat(tail.header("Content-Range"))
          .isEqualTo("bytes " + (size - 100) + "-" + (size - 1) + "/" + size);
      assertThat(tail.body()).hasSize(100);
    } finally {
      Files.deleteIfExists(big);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-034 — en-têtes de sécurité : nosniff présent sur 200 ; la CSP reste posée par"
          + " nginx (le service n'en pose aucune)")
  void noCspFromService() {
    String key = seed("photo.png", "photo.png", PNG);
    Response r = get(upload(key));
    assertThat(r.names())
        .doesNotContain("content-security-policy", "x-frame-options", "pragma", "expires");
    assertThat(Set.copyOf(r.names())).contains("x-content-type-options");
  }
}

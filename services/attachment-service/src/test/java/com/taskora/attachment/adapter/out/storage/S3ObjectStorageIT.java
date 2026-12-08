package com.taskora.attachment.adapter.out.storage;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.head;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.AsciiFallback;
import com.taskora.attachment.domain.model.ContentDisposition;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.support.S3Mock;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

/**
 * SC-ATTACH-024 (critique) — {@link S3ObjectStorage} contre s3mock (A-ATT-9 point 1, préfixe {@code
 * pref/} configuré {@code /pref/}) et contre WireMock pour les pannes et l'interception des
 * requêtes (A-ATT-9 point 2). « Absent » n'est jamais « erreur » (A-ATT-2 point 2) ; objet de 100
 * Mo en flux, mémoire du fil bornée (A-ATT-9 point 4) ; aucune clé hors motif ne peut atteindre
 * l'adaptateur.
 */
class S3ObjectStorageIT {
  private static final String BUCKET = "attachment-it";
  private static final String PREFIX = "pref/";
  private static final AtomicInteger SEQ = new AtomicInteger();
  private static WireMockServer wireMock;
  private static S3ObjectStorage storage;

  @TempDir Path tmp;

  @BeforeAll
  static void start() {
    S3Mock.bucket(BUCKET);
    wireMock = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    wireMock.start();
    storage = new S3ObjectStorage(settings(S3Mock.endpoint(), null), new IcuAsciiSlugger());
  }

  @AfterAll
  static void stop() throws Exception {
    if (storage != null) {
      storage.close();
    }
    if (wireMock != null) {
      wireMock.stop();
    }
  }

  @BeforeEach
  void resetWireMock() {
    wireMock.resetAll();
  }

  private static S3StorageSettings settings(String endpoint, String publicUrl) {
    return S3StorageSettings.of(
        BUCKET,
        S3Mock.REGION,
        S3Mock.TEST_KEY_ID,
        S3Mock.TEST_SECRET,
        endpoint,
        "/pref/",
        publicUrl);
  }

  private static S3ObjectStorage wireMockStorage() {
    return new S3ObjectStorage(
        new S3StorageSettings(
            BUCKET,
            S3Mock.REGION,
            S3Mock.TEST_KEY_ID,
            S3Mock.TEST_SECRET,
            wireMock.baseUrl(),
            "/pref/",
            null,
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            Duration.ofSeconds(4)),
        new IcuAsciiSlugger());
  }

  private static StorageKey newKey(String name) {
    String hex =
        HexFormat.of().formatHex(new byte[12]) + String.format("%08x", SEQ.incrementAndGet());
    return StorageKey.of("2026/12/" + hex + "/" + name);
  }

  private Path file(String content) throws IOException {
    Path p = Files.createTempFile(tmp, "src-", ".bin");
    Files.writeString(p, content);
    return p;
  }

  private static Map<String, String> query(URI uri) {
    Map<String, String> out = new LinkedHashMap<>();
    for (String pair : uri.getRawQuery().split("&")) {
      int i = pair.indexOf('=');
      out.put(
          URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
          URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
    }
    return out;
  }

  private static String s3Error(String code) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>"
        + code
        + "</Code><Message>m</Message></Error>";
  }

  // ------------------------------------------------------------------ s3mock

  @Test
  @DisplayName(
      "SC-ATTACH-024 — put : objet sous pref/<clé>, ContentType, CacheControl public, max-age=31536000,"
          + " immutable ; info, exists, download, openStream relisent les octets")
  void putAndReadBack() throws IOException {
    StorageKey key = newKey("Rapport-final.pdf");
    Path src = file("%PDF-1.4 contenu de test");
    storage.put(key, src, "application/pdf");

    HeadObjectResponse head = S3Mock.head(BUCKET, PREFIX + key.value());
    assertThat(head.contentType()).isEqualTo("application/pdf");
    assertThat(head.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
    assertThat(head.contentLength()).isEqualTo(Files.size(src));

    assertThat(storage.exists(key)).isTrue();
    assertThat(storage.info(key)).contains(new ObjectInfo(Files.size(src), "application/pdf"));
    Path target = tmp.resolve("copie.bin");
    storage.download(key, target);
    assertThat(target).hasSameBinaryContentAs(src);
    try (InputStream in = storage.openStream(key)) {
      assertThat(in.readAllBytes()).isEqualTo(Files.readAllBytes(src));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — absent : info vide, exists faux, delete sans erreur, download et openStream"
          + " → ObjectNotFoundException")
  void absent() {
    StorageKey key = newKey("absent.txt");
    assertThat(storage.info(key)).isEmpty();
    assertThat(storage.exists(key)).isFalse();
    storage.delete(key);
    assertThatThrownBy(() -> storage.download(key, tmp.resolve("x")))
        .isInstanceOf(ObjectNotFoundException.class);
    assertThatThrownBy(() -> storage.openStream(key)).isInstanceOf(ObjectNotFoundException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — deleteMany sur s3mock : 1 001 clés (dont absentes et doublons) toutes"
          + " supprimées ; liste vide sans effet")
  void deleteManyOnS3Mock() throws IOException {
    Path src = file("x");
    List<StorageKey> keys = new ArrayList<>();
    for (int i = 0; i < 1001; i++) {
      StorageKey k = newKey("f" + i + ".txt");
      if (i % 100 == 0) {
        storage.put(k, src, "text/plain");
      }
      keys.add(k);
    }
    keys.add(keys.getFirst());
    storage.deleteMany(List.of());
    storage.deleteMany(keys);
    for (int i = 0; i < 1001; i += 100) {
      assertThat(storage.exists(keys.get(i))).isFalse();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — diffusion sans URL publique : 302 présignée 60 min, chemin"
          + " /<bucket>/pref/<clé> (adressage par chemin), response-content-disposition et"
          + " response-content-type, private, max-age=600 ; l'URL sert l'objet")
  void presigned() throws Exception {
    StorageKey key = newKey("Echeancier-ete.pdf");
    storage.put(key, file("%PDF-1.4 x"), "application/pdf");
    String name = "Échéancier été.pdf";
    Delivery d = storage.deliveryFor(key, name, true, "application/pdf");
    assertThat(d).isInstanceOf(Delivery.Redirect.class);
    Delivery.Redirect r = (Delivery.Redirect) d;
    assertThat(r.status()).isEqualTo(302);
    assertThat(r.cacheControl()).isEqualTo("private, max-age=600");
    URI endpoint = URI.create(S3Mock.endpoint());
    assertThat(r.location().getHost()).isEqualTo(endpoint.getHost());
    assertThat(r.location().getRawPath()).isEqualTo("/" + BUCKET + "/" + PREFIX + key.value());
    Map<String, String> q = query(r.location());
    assertThat(q.get("X-Amz-Expires")).isEqualTo("3600");
    assertThat(q.get("response-content-type")).isEqualTo("application/pdf");
    assertThat(q.get("response-content-disposition"))
        .isEqualTo(
            ContentDisposition.make("inline", name, AsciiFallback.of(name, new IcuAsciiSlugger())));
    assertThat(q).containsKeys("X-Amz-Signature", "X-Amz-Credential");

    Delivery attachment = storage.deliveryFor(key, "x.svg", false, "application/octet-stream");
    assertThat(
            query(((Delivery.Redirect) attachment).location()).get("response-content-disposition"))
        .startsWith("attachment; ");

    HttpResponse<byte[]> served =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(r.location()).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    assertThat(served.statusCode()).isEqualTo(200);
    assertThat(new String(served.body(), StandardCharsets.UTF_8)).isEqualTo("%PDF-1.4 x");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — URL publique et affichage en ligne : 301 vers <URL publique>/pref/<clé>,"
          + " public, max-age=86400 ; en pièce jointe : 302 présignée ; aucun contrôle"
          + " d'existence")
  void publicUrl() throws Exception {
    try (S3ObjectStorage withPublic =
        new S3ObjectStorage(
            settings(S3Mock.endpoint(), "https://cdn.exemple.test/"), new IcuAsciiSlugger())) {
      StorageKey key = newKey("jamais-ecrit.png");
      Delivery d = withPublic.deliveryFor(key, "photo.png", true, "image/png");
      assertThat(d)
          .isEqualTo(
              new Delivery.Redirect(
                  301,
                  URI.create("https://cdn.exemple.test/" + PREFIX + key.value()),
                  "public, max-age=86400"));
      Delivery a = withPublic.deliveryFor(key, "photo.png", false, "image/png");
      assertThat(((Delivery.Redirect) a).status()).isEqualTo(302);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — describe : s3://<bucket>/<préfixe>, sans secret")
  void describe() {
    assertThat(storage.describe()).isEqualTo("s3://" + BUCKET + "/" + PREFIX);
    assertThat(storage.describe())
        .doesNotContain(S3Mock.TEST_SECRET)
        .doesNotContain(S3Mock.TEST_KEY_ID);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — objet de 100 Mo : put puis lecture complète d'openStream par tampons de 64 Kio,"
          + " allocation du fil < 32 Mio à chaque étape")
  void hundredMegabytesStreamed() throws Exception {
    Path big = tmp.resolve("creux-100mo.bin");
    try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw")) {
      f.setLength(100L * 1024 * 1024);
    }
    StorageKey key = newKey("gros.bin");
    com.sun.management.ThreadMXBean mx =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    long before = mx.getCurrentThreadAllocatedBytes();
    storage.put(key, big, "application/octet-stream");
    long putAllocated = mx.getCurrentThreadAllocatedBytes() - before;
    assertThat(putAllocated).as("allocation pendant put").isLessThan(32L * 1024 * 1024);

    byte[] buffer = new byte[64 * 1024];
    long total = 0;
    before = mx.getCurrentThreadAllocatedBytes();
    try (InputStream in = storage.openStream(key)) {
      int n;
      while ((n = in.read(buffer)) > 0) {
        total += n;
      }
    }
    long readAllocated = mx.getCurrentThreadAllocatedBytes() - before;
    assertThat(total).isEqualTo(100L * 1024 * 1024);
    assertThat(readAllocated).as("allocation pendant la lecture").isLessThan(32L * 1024 * 1024);
    storage.delete(key);
  }

  // ------------------------------------------------------------------ WireMock : interception

  @Test
  @DisplayName(
      "SC-ATTACH-024 — PutObject intercepté : Content-Type, Cache-Control, x-amz-server-side-encryption:"
          + " AES256, corps non découpé (ni STREAMING- ni aws-chunked)")
  void putHeaders() throws Exception {
    wireMock.stubFor(
        put(anyUrl()).willReturn(aResponse().withStatus(200).withHeader("ETag", "\"e\"")));
    StorageKey key = newKey("photo.png");
    try (S3ObjectStorage s = wireMockStorage()) {
      s.put(key, file("donnees"), "image/png");
    }
    List<LoggedRequest> puts =
        wireMock.findAll(
            putRequestedFor(urlPathEqualTo("/" + BUCKET + "/" + PREFIX + key.value())));
    assertThat(puts).hasSize(1);
    LoggedRequest req = puts.getFirst();
    assertThat(req.getHeader("Content-Type")).isEqualTo("image/png");
    assertThat(req.getHeader("Cache-Control")).isEqualTo("public, max-age=31536000, immutable");
    assertThat(req.getHeader("x-amz-server-side-encryption")).isEqualTo("AES256");
    assertThat(String.valueOf(req.getHeader("x-amz-content-sha256")))
        .doesNotStartWith("STREAMING-");
    assertThat(String.valueOf(req.getHeader("Content-Encoding"))).doesNotContain("aws-chunked");
    assertThat(req.getBodyAsString()).isEqualTo("donnees");
  }

  @ParameterizedTest(name = "HEAD → {0}")
  @ValueSource(ints = {403, 500, 503})
  @DisplayName(
      "SC-ATTACH-024 — info et exists : 403, 500 ou 503 → StorageUnavailableException, jamais"
          + " « absent » (DV-3 pour exists)")
  void infoErrorIsNeverAbsent(int status) throws Exception {
    wireMock.stubFor(head(anyUrl()).willReturn(aResponse().withStatus(status)));
    StorageKey key = newKey("x.pdf");
    try (S3ObjectStorage s = wireMockStorage()) {
      assertThatThrownBy(() -> s.info(key))
          .isInstanceOf(StorageUnavailableException.class)
          .satisfies(
              e -> assertThat(((StorageUnavailableException) e).operation()).isEqualTo("info"));
      assertThatThrownBy(() -> s.exists(key)).isInstanceOf(StorageUnavailableException.class);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — info et exists : 404 → vide et faux")
  void info404IsAbsent() throws Exception {
    wireMock.stubFor(head(anyUrl()).willReturn(aResponse().withStatus(404)));
    try (S3ObjectStorage s = wireMockStorage()) {
      StorageKey key = newKey("x.pdf");
      assertThat(s.info(key)).isEqualTo(Optional.empty());
      assertThat(s.exists(key)).isFalse();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — info sans Content-Type : application/octet-stream ; taille de Content-Length")
  void infoDefaultType() throws Exception {
    wireMock.stubFor(
        head(anyUrl()).willReturn(aResponse().withStatus(200).withHeader("Content-Length", "42")));
    try (S3ObjectStorage s = wireMockStorage()) {
      Optional<ObjectInfo> info = s.info(newKey("x.bin"));
      assertThat(info).isPresent();
      assertThat(info.get().size()).isEqualTo(42);
      assertThat(info.get().type()).isIn("application/octet-stream", "binary/octet-stream");
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — délai dépassé et connexion coupée : StorageUnavailableException")
  void timeoutAndReset() throws Exception {
    try (S3ObjectStorage s = wireMockStorage()) {
      wireMock.stubFor(
          head(anyUrl()).willReturn(aResponse().withStatus(200).withFixedDelay(10_000)));
      assertThatThrownBy(() -> s.info(newKey("lent.pdf")))
          .isInstanceOf(StorageUnavailableException.class);
      wireMock.resetAll();
      wireMock.stubFor(
          any(anyUrl()).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
      assertThatThrownBy(() -> s.info(newKey("coupe.pdf")))
          .isInstanceOf(StorageUnavailableException.class);
      assertThatThrownBy(() -> s.put(newKey("coupe.pdf"), file("x"), "text/plain"))
          .isInstanceOf(StorageUnavailableException.class);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — GetObject 404 NoSuchKey : ObjectNotFoundException (openStream, download)")
  void getNoSuchKey() throws Exception {
    wireMock.stubFor(
        get(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(s3Error("NoSuchKey"))));
    try (S3ObjectStorage s = wireMockStorage()) {
      assertThatThrownBy(() -> s.openStream(newKey("x.pdf")))
          .isInstanceOf(ObjectNotFoundException.class);
      assertThatThrownBy(() -> s.download(newKey("x.pdf"), tmp.resolve("y")))
          .isInstanceOf(ObjectNotFoundException.class);
    }
  }

  @ParameterizedTest(name = "{0} clés → {1} requête(s)")
  @org.junit.jupiter.params.provider.CsvSource({"0, 0", "1, 1", "1000, 1", "1001, 2", "2500, 3"})
  @DisplayName(
      "SC-ATTACH-024 — deleteMany : lots de 1 000 (DeleteObjects, quiet), liste vide sans requête")
  void deleteManyBatches(int count, int requests) throws Exception {
    wireMock.stubFor(
        post(urlMatching(".*\\?delete.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/xml")
                    .withBody("<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult/>")));
    List<StorageKey> keys = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      keys.add(newKey("d" + i + ".txt"));
    }
    try (S3ObjectStorage s = wireMockStorage()) {
      s.deleteMany(keys);
    }
    List<LoggedRequest> posts = wireMock.findAll(postRequestedFor(urlMatching(".*\\?delete.*")));
    assertThat(posts).hasSize(requests);
    int objects = 0;
    for (LoggedRequest p : posts) {
      String body = p.getBodyAsString();
      assertThat(body).contains("<Quiet>true</Quiet>");
      int n = body.split("<Object>", -1).length - 1;
      assertThat(n).isLessThanOrEqualTo(1000);
      objects += n;
    }
    assertThat(objects).isEqualTo(count);
    if (count > 0) {
      assertThat(posts.getFirst().getBodyAsString())
          .contains("<Key>" + PREFIX + keys.getFirst().value() + "</Key>");
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — deleteMany : clés en double envoyées une seule fois")
  void deleteManyDeduplicates() throws Exception {
    wireMock.stubFor(
        post(urlMatching(".*\\?delete.*"))
            .willReturn(aResponse().withStatus(200).withBody("<DeleteResult/>")));
    StorageKey a = newKey("a.txt");
    StorageKey b = newKey("b.txt");
    try (S3ObjectStorage s = wireMockStorage()) {
      s.deleteMany(List.of(a, b, a, b, a));
    }
    String body =
        wireMock
            .findAll(postRequestedFor(urlMatching(".*\\?delete.*")))
            .getFirst()
            .getBodyAsString();
    assertThat(body.split("<Object>", -1).length - 1).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — DeleteObjects partiel (Errors non vide) : StorageUnavailableException"
          + "(deleteMany, nombre d'erreurs, code de la première)")
  void deleteManyPartial() throws Exception {
    StorageKey a = newKey("a.txt");
    StorageKey b = newKey("b.txt");
    wireMock.stubFor(
        post(urlMatching(".*\\?delete.*"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult>"
                            + "<Error><Key>pref/"
                            + a.value()
                            + "</Key><Code>AccessDenied</Code><Message>m</Message></Error>"
                            + "<Error><Key>pref/"
                            + b.value()
                            + "</Key><Code>InternalError</Code><Message>m</Message></Error>"
                            + "</DeleteResult>")));
    try (S3ObjectStorage s = wireMockStorage()) {
      assertThatThrownBy(() -> s.deleteMany(List.of(a, b)))
          .isInstanceOf(StorageUnavailableException.class)
          .satisfies(e -> {
            StorageUnavailableException u = (StorageUnavailableException) e;
            assertThat(u.operation()).isEqualTo("deleteMany");
            assertThat(u.keyCount()).isEqualTo(2);
            assertThat(u.errorCode()).isEqualTo("AccessDenied");
            assertThat(String.valueOf(u.getMessage()))
                .doesNotContain(a.value())
                .doesNotContain(BUCKET);
          });
    }
  }

  @Test
  @DisplayName("SC-ATTACH-024 — PutObject 403 : StorageUnavailableException(put, 1, AccessDenied)")
  void put403() throws Exception {
    wireMock.stubFor(
        put(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withHeader("Content-Type", "application/xml")
                    .withBody(s3Error("AccessDenied"))));
    try (S3ObjectStorage s = wireMockStorage()) {
      assertThatThrownBy(() -> s.put(newKey("x.txt"), file("x"), "text/plain"))
          .isInstanceOf(StorageUnavailableException.class)
          .satisfies(e -> {
            StorageUnavailableException u = (StorageUnavailableException) e;
            assertThat(u.operation()).isEqualTo("put");
            assertThat(u.keyCount()).isEqualTo(1);
            assertThat(u.errorCode()).isEqualTo("AccessDenied");
          });
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-024 — identifiants vides : chaîne d'identifiants par défaut, aucune erreur à la"
          + " construction")
  void defaultCredentialsChain() {
    S3StorageSettings s =
        S3StorageSettings.of(BUCKET, S3Mock.REGION, "", "", wireMock.baseUrl(), "", null);
    assertThat(s.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(s.socketTimeout()).isEqualTo(Duration.ofSeconds(60));
    assertThat(s.apiCallAttemptTimeout()).isEqualTo(Duration.ofSeconds(300));
    try (S3ObjectStorage storage = new S3ObjectStorage(s, new IcuAsciiSlugger())) {
      assertThat(storage.describe()).isEqualTo("s3://" + BUCKET + "/");
    }
  }

  @ParameterizedTest(name = "« {0} »")
  @ValueSource(
      strings = {
        "../etc/passwd",
        "2026/11/abc/x",
        "2026/12/0123456789abcdef0123456789abcdef/../x",
        "2026/12/0123456789ABCDEF0123456789ABCDEF/x.pdf",
        "/2026/12/0123456789abcdef0123456789abcdef/x.pdf",
        "2026/12/0123456789abcdef0123456789abcdef/.htaccess",
        ""
      })
  @DisplayName(
      "SC-ATTACH-024 — garde du port : StorageKey refuse toute clé hors motif, elle n'atteint"
          + " jamais l'adaptateur")
  void keyGuard(String raw) {
    assertThatThrownBy(() -> StorageKey.of(raw)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StorageKey(raw)).isInstanceOf(IllegalArgumentException.class);
    assertThat(wireMock.getAllServeEvents()).isEmpty();
  }
}

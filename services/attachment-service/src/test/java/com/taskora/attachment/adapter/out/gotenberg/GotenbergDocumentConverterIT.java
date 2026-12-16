package com.taskora.attachment.adapter.out.gotenberg;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.attachment.application.port.out.ConversionFailedException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-054 (requête exacte) et SC-ATTACH-055 (pannes réelles du transport, délais, borne) de
 * l'adaptateur Gotenberg (A-ATT-24), contre WireMock et des sockets de test. Les délais et la borne
 * sont réduits par le constructeur.
 */
class GotenbergDocumentConverterIT {
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));
  private static final byte[] ORIGINAL =
      "octets de l'original \u0000\r\n--ÿ".getBytes(StandardCharsets.ISO_8859_1);
  private static final byte[] PDF = "%PDF-1.7\nrendu\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
  private static final long MAX = 1024;

  @TempDir Path dir;

  @BeforeAll
  static void start() {
    WIRE.start();
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @BeforeEach
  void reset() {
    WIRE.resetAll();
  }

  private static GotenbergDocumentConverter converter(String baseUrl) {
    return new GotenbergDocumentConverter(
        URI.create(baseUrl), Duration.ofSeconds(1), Duration.ofSeconds(2), MAX);
  }

  private Path source() throws IOException {
    return Files.write(dir.resolve("source"), ORIGINAL);
  }

  private Path target() {
    return dir.resolve("cible.pdf");
  }

  private void convert(String baseUrl) throws IOException {
    converter(baseUrl).convert(source(), "docx", target());
  }

  private static void stubPdf(byte[] body) {
    WIRE.stubFor(
        post(urlPathEqualTo("/forms/libreoffice/convert"))
            .willReturn(aResponse().withStatus(200).withBody(body)));
  }

  @ParameterizedTest(name = ".{0}")
  @ValueSource(strings = {"docx", "xlsx", "odt", "numbers"})
  @DisplayName(
      "SC-ATTACH-054 requête exacte : POST /forms/libreoffice/convert, HTTP/1.1, une seule partie files, filename document.<ext>, octets identiques")
  void exactRequest(String extension) throws IOException {
    stubPdf(PDF);
    converter(WIRE.baseUrl()).convert(source(), extension, target());
    List<LoggedRequest> requests =
        WIRE.findAll(com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(anyUrl()));
    assertThat(requests).hasSize(1);
    LoggedRequest request = requests.getFirst();
    assertThat(request.getMethod().getName()).isEqualTo("POST");
    assertThat(request.getUrl()).isEqualTo("/forms/libreoffice/convert");
    assertThat(request.getProtocol()).isEqualTo("HTTP/1.1");
    assertThat(request.containsHeader("Upgrade")).as("pas de négociation h2c").isFalse();
    String type = request.getHeader("Content-Type");
    assertThat(type).startsWith("multipart/form-data");
    Matcher m = Pattern.compile("boundary=\"?([^\";]+)\"?").matcher(type);
    assertThat(m.find()).isTrue();
    String delimiter = "--" + m.group(1);
    String body = new String(request.getBody(), StandardCharsets.ISO_8859_1);
    assertThat(body).startsWith(delimiter + "\r\n").contains("\r\n" + delimiter + "--");
    String inner =
        body.substring(delimiter.length() + 2, body.lastIndexOf("\r\n" + delimiter + "--"));
    assertThat(inner).as("une seule partie").doesNotContain(delimiter);
    int split = inner.indexOf("\r\n\r\n");
    String head = inner.substring(0, split);
    assertThat(head).contains("name=\"files\"").contains("filename=\"document." + extension + "\"");
    assertThat(head.toLowerCase(Locale.ROOT)).contains("content-type: application/octet-stream");
    assertThat(inner.substring(split + 4).getBytes(StandardCharsets.ISO_8859_1))
        .isEqualTo(ORIGINAL);
    assertThat(Files.readAllBytes(target())).isEqualTo(PDF);
  }

  @Test
  @DisplayName("SC-ATTACH-054 le corps rendu n'est pas contrôlé : écrit tel quel dans la cible")
  void bodyIsNotInspected() throws IOException {
    byte[] notAPdf = "pas un PDF".getBytes(StandardCharsets.US_ASCII);
    stubPdf(notAPdf);
    convert(WIRE.baseUrl());
    assertThat(Files.readAllBytes(target())).isEqualTo(notAPdf);
  }

  @Test
  @DisplayName("SC-ATTACH-055 connexion refusée : ConversionFailedException")
  void connectionRefused() throws IOException {
    int port;
    try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      port = s.getLocalPort();
    }
    assertThatThrownBy(() -> convert("http://127.0.0.1:" + port))
        .isInstanceOf(ConversionFailedException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 connexion non acceptée (adresse non routable) : ConversionFailedException dans le délai de connexion")
  void connectionNotAccepted() {
    assertTimeoutPreemptively(
        Duration.ofSeconds(10),
        () ->
            assertThatThrownBy(() -> convert("http://10.255.255.1:3000"))
                .isInstanceOf(ConversionFailedException.class));
  }

  @Test
  @DisplayName("SC-ATTACH-055 réponse après le délai : ConversionFailedException")
  void responseAfterTimeout() {
    WIRE.stubFor(
        any(anyUrl()).willReturn(aResponse().withStatus(200).withBody(PDF).withFixedDelay(15000)));
    assertTimeoutPreemptively(
        Duration.ofSeconds(10),
        () ->
            assertThatThrownBy(() -> convert(WIRE.baseUrl()))
                .isInstanceOf(ConversionFailedException.class));
  }

  @ParameterizedTest(name = "statut {0}")
  @ValueSource(ints = {400, 404, 500, 503})
  @DisplayName(
      "SC-ATTACH-055 statut non 2xx : ConversionFailedException, sans le corps de Gotenberg ni l'URL dans le message")
  void non2xx(int status) {
    WIRE.stubFor(
        any(anyUrl()).willReturn(aResponse().withStatus(status).withBody("corps-sentinelle")));
    assertThatThrownBy(() -> convert(WIRE.baseUrl()))
        .isInstanceOf(ConversionFailedException.class)
        .satisfies(e ->
            assertThat(String.valueOf(e.getMessage()))
                .doesNotContain("corps-sentinelle")
                .doesNotContain("127.0.0.1"));
  }

  @Test
  @DisplayName("SC-ATTACH-055 redirection refusée : non suivie, ConversionFailedException")
  void redirectIsNotFollowed() {
    WIRE.stubFor(
        post(urlPathEqualTo("/forms/libreoffice/convert"))
            .willReturn(aResponse().withStatus(307).withHeader("Location", "/ailleurs")));
    WIRE.stubFor(
        post(urlPathEqualTo("/ailleurs")).willReturn(aResponse().withStatus(200).withBody(PDF)));
    assertThatThrownBy(() -> convert(WIRE.baseUrl())).isInstanceOf(ConversionFailedException.class);
    assertThat(WIRE.getAllServeEvents())
        .extracting(e -> ((Request) e.getRequest()).getUrl())
        .containsExactly("/forms/libreoffice/convert");
  }

  @Test
  @DisplayName("SC-ATTACH-055 PDF de la taille maximale exacte : accepté")
  void exactlyMaximumSize() throws IOException {
    byte[] body = new byte[(int) MAX];
    stubPdf(body);
    convert(WIRE.baseUrl());
    assertThat(Files.size(target())).isEqualTo(MAX);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 PDF d'un octet de trop, Content-Length annoncé : ConversionFailedException (DV-27)")
  void oneByteTooMany() {
    stubPdf(new byte[(int) MAX + 1]);
    assertThatThrownBy(() -> convert(WIRE.baseUrl())).isInstanceOf(ConversionFailedException.class);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 flux sans fin ni Content-Length : lecture interrompue à la borne, ConversionFailedException (DV-27)")
  void endlessFastStream() throws Exception {
    try (RawServer server =
        new RawServer(out -> {
          out.write(ascii("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"));
          byte[] chunk = ascii("400\r\n" + "x".repeat(1024) + "\r\n");
          while (true) {
            out.write(chunk);
            out.flush();
          }
        })) {
      assertTimeoutPreemptively(
          Duration.ofSeconds(10),
          () ->
              assertThatThrownBy(() -> convert(server.url()))
                  .isInstanceOf(ConversionFailedException.class));
    }
  }

  @Test
  @DisplayName("SC-ATTACH-055 connexion coupée au milieu du corps : ConversionFailedException")
  void cutMidBody() throws Exception {
    try (RawServer server =
        new RawServer(out -> {
          out.write(ascii("HTTP/1.1 200 OK\r\nContent-Length: 900\r\n\r\n%PDF-1.7 debut"));
          out.flush();
        })) {
      assertThatThrownBy(() -> convert(server.url())).isInstanceOf(ConversionFailedException.class);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 en-têtes reçus puis réponse qui ne se termine jamais : ConversionFailedException au délai de la réponse complète")
  void responseNeverEnds() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    try (RawServer server =
        new RawServer(out -> {
          out.write(ascii("HTTP/1.1 200 OK\r\nContent-Length: 900\r\n\r\n%PDF"));
          out.flush();
          try {
            if (!release.await(60, TimeUnit.SECONDS)) {
              out.close();
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        })) {
      try {
        assertTimeoutPreemptively(
            Duration.ofSeconds(15),
            () ->
                assertThatThrownBy(() -> convert(server.url()))
                    .isInstanceOf(ConversionFailedException.class));
      } finally {
        release.countDown();
      }
    }
  }

  private static byte[] ascii(String s) {
    return s.getBytes(StandardCharsets.US_ASCII);
  }

  /** Serveur HTTP brut d'une seule réponse : absorbe la requête, puis exécute le scénario. */
  private static final class RawServer implements AutoCloseable {
    interface Script {
      void run(OutputStream out) throws IOException;
    }

    private final ServerSocket server;
    private final Thread thread;
    private volatile Socket client;

    RawServer(Script script) throws IOException {
      server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
      thread =
          new Thread(() -> {
            try (Socket s = server.accept()) {
              client = s;
              readRequest(s.getInputStream());
              script.run(s.getOutputStream());
            } catch (IOException e) {
              // le client a fermé : attendu
            }
          });
      thread.setDaemon(true);
      thread.start();
    }

    private static void readRequest(InputStream in) throws IOException {
      StringBuilder head = new StringBuilder();
      while (!head.toString().endsWith("\r\n\r\n")) {
        int b = in.read();
        if (b < 0) {
          return;
        }
        head.append((char) b);
      }
      String lower = head.toString().toLowerCase(Locale.ROOT);
      Matcher length = Pattern.compile("content-length: *(\\d+)").matcher(lower);
      if (length.find()) {
        in.readNBytes(Integer.parseInt(length.group(1)));
        return;
      }
      StringBuilder body = new StringBuilder();
      while (!body.toString().endsWith("0\r\n\r\n")) {
        int b = in.read();
        if (b < 0) {
          return;
        }
        body.append((char) b);
      }
    }

    String url() {
      return "http://127.0.0.1:" + server.getLocalPort();
    }

    @Override
    public void close() throws IOException {
      server.close();
      Socket s = client;
      if (s != null) {
        s.close();
      }
    }
  }
}

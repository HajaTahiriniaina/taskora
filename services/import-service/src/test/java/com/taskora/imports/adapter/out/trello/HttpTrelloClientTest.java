package com.taskora.imports.adapter.out.trello;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.support.TrelloSimulator;
import com.taskora.imports.support.TrelloTestCredentials;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-030 (critique, SC-IMPORT-012, 026) et SC-IMPORT-032 (critique, SC-IMPORT-007, 010, 011)
 * — client Trello contre un Trello simulé (WireMock HTTPS, résolveur DNS de test fourni par le
 * constructeur). Divergences voulues nommées : EI5 (flux sans longueur coupé à 100 Mio + 1), EI7
 * (panne réseau de {@code check}), ID2 (redirection hors liste blanche refusée sans connexion).
 */
class HttpTrelloClientTest {
  private static final long LIMIT = 100L * 1024 * 1024;
  private static final String CARD = "5f0b9c1a2d3e4f5061728394";
  private static final String ATTACHMENT = "5f0b9c1a2d3e4f5061728395";
  private static final String PATH =
      "/1/cards/" + CARD + "/attachments/" + ATTACHMENT + "/download/f.bin";
  private static final String URL = "https://trello.com" + PATH;
  private static final TrelloCredentials CREDENTIALS =
      new TrelloCredentials(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);
  private static final String AUTHORIZATION =
      "OAuth oauth_consumer_key=\""
          + TrelloTestCredentials.KEY
          + "\", oauth_token=\""
          + TrelloTestCredentials.TOKEN
          + "\"";

  private HttpTrelloClient client;

  @BeforeEach
  void setUp() {
    TrelloSimulator.reset();
    client =
        new HttpTrelloClient(
            new TrelloSimulator.Resolver(),
            TrelloSimulator.trustingContext(),
            Duration.ofSeconds(2));
  }

  /** Destination qui compte les octets reçus et ne garde que le début. */
  private static final class Sink extends OutputStream {
    long count;
    final ByteArrayOutputStream head = new ByteArrayOutputStream();

    @Override
    public void write(int b) {
      if (head.size() < 1024) {
        head.write(b);
      }
      count++;
    }

    @Override
    public void write(byte[] b, int off, int len) {
      if (head.size() < 1024) {
        head.write(b, off, Math.min(len, 1024 - head.size()));
      }
      count += len;
    }
  }

  private TrelloResult download(String url, Sink sink) {
    return client.download(CREDENTIALS, url, sink, Duration.ofSeconds(20));
  }

  private static void stub(String path, int status, String body) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(path)).willReturn(aResponse().withStatus(status).withBody(body)));
  }

  private static List<LoggedRequest> requests() {
    return TrelloSimulator.SERVER.findAll(anyRequestedFor(anyUrl()));
  }

  // ------------------------------------------------------------------ SC-IMPORT-030

  @Test
  @DisplayName(
      "SC-IMPORT-030 téléchargement : GET sur l'URL, Authorization OAuth exact, contenu reçu")
  void downloadSucceeds() {
    stub(PATH, 200, "contenu du fichier");
    Sink sink = new Sink();
    assertThat(download(URL, sink)).isEqualTo(new TrelloResult.Downloaded(18));
    assertThat(sink.head.toString()).isEqualTo("contenu du fichier");
    assertThat(requests()).hasSize(1);
    LoggedRequest r = requests().getFirst();
    assertThat(r.getMethod().getName()).isEqualTo("GET");
    assertThat(r.getHeader("Authorization")).isEqualTo(AUTHORIZATION);
    assertThat(TrelloSimulator.RESOLVED).containsExactly("trello.com");
  }

  static Stream<Arguments> forbiddenUrls() {
    String tail = "/1/cards/" + CARD + "/attachments/" + ATTACHMENT + "/download/f.bin";
    return Stream.of(
        Arguments.of("adresse de métadonnées du cloud", "https://169.254.169.254" + tail),
        Arguments.of("schéma http", "http://trello.com" + tail),
        Arguments.of("hôte voisin trello.com.evil.com", "https://trello.com.evil.com" + tail),
        Arguments.of("informations d'utilisateur", "https://trello.com@evil.example.test" + tail),
        Arguments.of("autre port", "https://trello.com:8443" + tail),
        Arguments.of("hors du motif FILE_URL", "https://trello.com/1/members/me"),
        Arguments.of("schéma ftp", "ftp://trello.com" + tail),
        Arguments.of("URL vide", ""));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("forbiddenUrls")
  @DisplayName("SC-IMPORT-030 URL hors liste ou hors motif : aucune résolution, aucune connexion")
  void forbiddenUrl(String label, String url) {
    assertThat(download(url, new Sink())).isInstanceOf(TrelloResult.NetworkError.class);
    assertThat(TrelloSimulator.RESOLVED).isEmpty();
    assertThat(TrelloSimulator.tripwireConnections()).isZero();
    assertThat(requests()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-030 redirection vers api.trello.com : suivie, Authorization sur chaque saut de la liste")
  void redirectInsideAllowlist() {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", "https://api.trello.com/1/files/x")));
    stub("/1/files/x", 200, "ok");
    Sink sink = new Sink();
    assertThat(download(URL, sink)).isEqualTo(new TrelloResult.Downloaded(2));
    assertThat(TrelloSimulator.RESOLVED).containsExactly("trello.com", "api.trello.com");
    assertThat(requests())
        .hasSize(2)
        .allSatisfy(r -> assertThat(r.getHeader("Authorization")).isEqualTo(AUTHORIZATION));
  }

  private static void redirectChain(int hops) {
    // PATH -> /h1 -> /h2 ... : « hops » redirections, puis 200.
    String previous = PATH;
    for (int i = 1; i <= hops; i++) {
      String next = "/h" + i;
      TrelloSimulator.SERVER.stubFor(
          get(urlPathEqualTo(previous))
              .willReturn(
                  aResponse().withStatus(302).withHeader("Location", "https://trello.com" + next)));
      previous = next;
    }
    stub(previous, 200, "fin");
  }

  @Test
  @DisplayName("SC-IMPORT-030 trois redirections HTTPS dans la liste : suivies")
  void threeRedirectionsFollowed() {
    redirectChain(3);
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.Downloaded(3));
    assertThat(requests()).hasSize(4);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-030 quatrième redirection : refusée, le quatrième saut n'est jamais appelé")
  void fourthRedirectionRefused() {
    redirectChain(4);
    assertThat(download(URL, new Sink())).isInstanceOf(TrelloResult.NetworkError.class);
    assertThat(requests()).hasSize(4);
    assertThat(requests().stream().map(LoggedRequest::getUrl)).doesNotContain("/h4");
  }

  static Stream<Arguments> hostileRedirects() {
    return Stream.of(
        Arguments.of("vers http (rétrogradation)", "http://trello.com/x"),
        Arguments.of("ID2 vers un hôte hors liste", "https://evil.example.test/x"),
        Arguments.of(
            "ID2 vers l'adresse de métadonnées", "https://169.254.169.254/latest/meta-data"),
        Arguments.of(
            "ID2 vers trello.com.evil.example.test", "https://trello.com.evil.example.test/x"),
        Arguments.of("vers un autre port", "https://trello.com:8443/x"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("hostileRedirects")
  @DisplayName(
      "SC-IMPORT-012 redirection hostile : refusée, aucune connexion hors liste, un seul appel à Trello")
  void hostileRedirect(String label, String location) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(302).withHeader("Location", location)));
    assertThat(download(URL, new Sink())).isInstanceOf(TrelloResult.NetworkError.class);
    assertThat(TrelloSimulator.RESOLVED).containsExactly("trello.com");
    assertThat(TrelloSimulator.tripwireConnections()).isZero();
    assertThat(requests()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-030 nom de la liste blanche résolu vers 10.0.0.1 : aucune connexion, résultat réseau immédiat")
  void allowlistedNameResolvingToPrivateAddress() {
    DnsResolver system =
        new DnsResolver() {
          @Override
          public InetAddress[] resolve(String host) throws UnknownHostException {
            return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {10, 0, 0, 1})};
          }

          @Override
          public String resolveCanonicalHostname(String host) {
            return host;
          }
        };
    HttpTrelloClient production =
        new HttpTrelloClient(new TrelloHostResolver(system), TrelloSimulator.trustingContext());
    long start = System.nanoTime();
    assertThat(production.download(CREDENTIALS, URL, new Sink(), Duration.ofSeconds(20)))
        .isInstanceOf(TrelloResult.NetworkError.class);
    assertThat(production.check(CREDENTIALS)).isInstanceOf(TrelloResult.NetworkError.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .as("refus sans tentative de connexion (10 s de délai sinon)")
        .isLessThan(Duration.ofSeconds(5));
    assertThat(requests()).isEmpty();
  }

  @Test
  @DisplayName("SC-IMPORT-031 aucune valeur secrète conservée dans un champ du client")
  void credentialsNotKept() throws IllegalAccessException {
    stub(PATH, 200, "x");
    download(URL, new Sink());
    for (Field f : HttpTrelloClient.class.getDeclaredFields()) {
      f.setAccessible(true);
      String value = String.valueOf(f.get(client));
      assertThat(value)
          .as(f.getName())
          .doesNotContain(TrelloTestCredentials.KEY)
          .doesNotContain(TrelloTestCredentials.TOKEN);
      assertThat(f.getType()).as(f.getName()).isNotEqualTo(TrelloCredentials.class);
    }
  }

  // ------------------------------------------------------------------ SC-IMPORT-032

  @Test
  @DisplayName("SC-IMPORT-032 401 : jeton refusé (422 pour le navigateur)")
  void unauthorized() {
    stub(PATH, 401, "");
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.TokenRejected());
  }

  @Test
  @DisplayName("SC-IMPORT-032 404 : introuvable")
  void notFound() {
    stub(PATH, 404, "");
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.NotFound());
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 403, 500, 502, 503})
  @DisplayName("SC-IMPORT-032 autre statut : refusé(n)")
  void refused(int status) {
    stub(PATH, status, "");
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.Refused(status));
  }

  @ParameterizedTest(name = "Retry-After {0} -> {1} s")
  @org.junit.jupiter.params.provider.CsvSource({"30, 30", "600, 60", "1, 1", "60, 60"})
  @DisplayName("SC-IMPORT-032 429 : débit limité, délai borné de 1 à 60 s")
  void rateLimited(String header, int expected) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", header)));
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.RateLimited(expected));
  }

  @Test
  @DisplayName("SC-IMPORT-032 429 sans Retry-After : 10 s")
  void rateLimitedWithoutHeader() {
    stub(PATH, 429, "");
    assertThat(download(URL, new Sink())).isEqualTo(new TrelloResult.RateLimited(10));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-010 Content-Length de 150 Mio annoncé : trop gros dès les en-têtes, aucun octet lu")
  void announcedTooLarge() {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Length", String.valueOf(150L * 1024 * 1024))
                    .withBody("court")));
    Sink sink = new Sink();
    assertThat(download(URL, sink)).isEqualTo(new TrelloResult.TooLarge());
    assertThat(sink.count).as("corps non lu").isZero();
  }

  private static String streamUrl(long bytes) {
    return "https://trello.com/1/cards/"
        + CARD
        + "/attachments/"
        + ATTACHMENT
        + "/download/"
        + bytes;
  }

  @Test
  @DisplayName("SC-IMPORT-032 EI5 flux sans longueur de 100 Mio + 1 octet : coupé, trop gros")
  void streamedTooLarge() {
    TrelloSimulator.routeToStreams("trello.com");
    Sink sink = new Sink();
    assertThat(download(streamUrl(LIMIT + 1), sink)).isEqualTo(new TrelloResult.TooLarge());
    assertThat(sink.count).as("au plus 100 Mio + 1 octet écrits").isLessThanOrEqualTo(LIMIT + 1);
  }

  @Test
  @DisplayName("SC-IMPORT-032 flux sans longueur de exactement 100 Mio : copié")
  void streamedAtTheLimit() {
    TrelloSimulator.routeToStreams("trello.com");
    Sink sink = new Sink();
    assertThat(download(streamUrl(LIMIT), sink)).isEqualTo(new TrelloResult.Downloaded(LIMIT));
    assertThat(sink.count).isEqualTo(LIMIT);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "CONNECTION_RESET_BY_PEER",
        "EMPTY_RESPONSE",
        "MALFORMED_RESPONSE_CHUNK",
        "RANDOM_DATA_THEN_CLOSE"
      })
  @DisplayName("SC-IMPORT-032 coupure réseau : erreur réseau")
  void networkCut(String fault) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withFault(Fault.valueOf(fault))));
    assertThat(download(URL, new Sink())).isInstanceOf(TrelloResult.NetworkError.class);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-032 délai : échéance atteinte, résultat « échéance » sans attendre la réponse")
  void deadline() {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(200).withBody("tard").withFixedDelay(3000)));
    long start = System.nanoTime();
    TrelloResult result = client.download(CREDENTIALS, URL, new Sink(), Duration.ofMillis(400));
    assertThat(result).isEqualTo(new TrelloResult.Timeout());
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
  }

  // ------------------------------------------------------------------ check (IF16, EI7)

  @Test
  @DisplayName(
      "SC-IMPORT-007 check : GET members/me?fields=fullName,username sur api.trello.com, compte rendu")
  void checkOk() {
    TrelloSimulator.SERVER.stubFor(
        get(urlEqualTo("/1/members/me?fields=fullName,username"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"fullName\":\"Ada Lovelace\",\"username\":\"ada\"}")));
    assertThat(client.check(CREDENTIALS))
        .isEqualTo(new TrelloResult.Checked(new TrelloAccount("Ada Lovelace", "ada")));
    assertThat(TrelloSimulator.RESOLVED).containsExactly("api.trello.com");
    TrelloSimulator.SERVER.verify(
        1,
        getRequestedFor(urlEqualTo("/1/members/me?fields=fullName,username"))
            .withHeader(
                "Authorization",
                com.github.tomakehurst.wiremock.client.WireMock.equalTo(AUTHORIZATION)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "pas du json", "[]", "{\"fullName\":null}"})
  @DisplayName("SC-IMPORT-007 check : corps illisible, chaînes vides")
  void checkUnreadableBody(String body) {
    stub("/1/members/me", 200, body);
    assertThat(client.check(CREDENTIALS))
        .isEqualTo(new TrelloResult.Checked(new TrelloAccount("", "")));
  }

  @Test
  @DisplayName("SC-IMPORT-007 check 401 : jeton refusé ; 500 : refusé(500)")
  void checkStatuses() {
    stub("/1/members/me", 401, "");
    assertThat(client.check(CREDENTIALS)).isEqualTo(new TrelloResult.TokenRejected());
    TrelloSimulator.SERVER.resetAll();
    stub("/1/members/me", 500, "");
    assertThat(client.check(CREDENTIALS)).isEqualTo(new TrelloResult.Refused(500));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-032 EI7 check en panne réseau ou hors délai : erreur réseau / échéance (502 côté web)")
  void checkNetworkAndDeadline() {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me"))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    assertThat(client.check(CREDENTIALS)).isInstanceOf(TrelloResult.NetworkError.class);
    TrelloSimulator.SERVER.resetAll();
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me"))
            .willReturn(aResponse().withStatus(200).withBody("{}").withFixedDelay(4000)));
    long start = System.nanoTime();
    assertThat(client.check(CREDENTIALS)).isEqualTo(new TrelloResult.Timeout());
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(3500));
  }
}

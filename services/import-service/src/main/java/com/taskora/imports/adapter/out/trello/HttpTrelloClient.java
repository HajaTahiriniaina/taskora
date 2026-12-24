package com.taskora.imports.adapter.out.trello;

import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.domain.trello.TrelloFileUrl;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.ManagedHttpClientConnectionFactory;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http2.HttpVersionPolicy;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Timeout;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client Trello sur Apache HttpClient 5 classique (I-ADR-4) : liste blanche dans le code,
 * redirections suivies à la main, identifiants jamais conservés, aucun journal.
 */
public class HttpTrelloClient implements TrelloClientPort, AutoCloseable {
  private static final Set<String> ALLOWED_HOSTS = Set.of("trello.com", "api.trello.com");
  private static final URI ME =
      URI.create("https://api.trello.com/1/members/me?fields=fullName,username");
  private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
  private static final int MAX_REDIRECTS = 3;
  private static final long MAX_FILE_BYTES = 100L * 1024 * 1024;
  private static final int MAX_ACCOUNT_BYTES = 64 * 1024;
  private static final int MAX_HEADER_LINE = 16 * 1024;
  private static final int MAX_HEADERS = 200;
  private static final Duration AFTER_DEADLINE = Duration.ofMillis(100);
  private static final Duration IO_TIMEOUT = Duration.ofSeconds(10);
  private static final Pattern LEADING_INTEGER = Pattern.compile("^\\s*([+-]?[0-9]{1,9})");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final CloseableHttpClient client;
  private final Duration checkDeadline;

  /**
   * Crée le client (échéance de {@code check} : 20 s).
   *
   * @param dnsResolver seule source d'adresses
   * @param sslContext contexte TLS
   */
  public HttpTrelloClient(DnsResolver dnsResolver, SSLContext sslContext) {
    this(dnsResolver, sslContext, Duration.ofSeconds(20));
  }

  /**
   * Crée le client avec une échéance de {@code check} donnée (réglage des tests).
   *
   * @param dnsResolver seule source d'adresses
   * @param sslContext contexte TLS
   * @param checkDeadline échéance totale de {@code check}
   */
  public HttpTrelloClient(DnsResolver dnsResolver, SSLContext sslContext, Duration checkDeadline) {
    this.checkDeadline = checkDeadline;
    Timeout io = Timeout.of(IO_TIMEOUT);
    // Ni propriétés système (aucun mandataire), ni redirection, ni nouvel essai, ni réutilisation.
    this.client =
        HttpClients.custom()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(dnsResolver)
                    // Sans borne par défaut : un en-tête géant serait gardé avant tout contrôle.
                    .setConnectionFactory(
                        ManagedHttpClientConnectionFactory.builder()
                            .http1Config(
                                Http1Config.custom()
                                    .setMaxLineLength(MAX_HEADER_LINE)
                                    .setMaxHeaderCount(MAX_HEADERS)
                                    .build())
                            .build())
                    .setTlsSocketStrategy(
                        ClientTlsStrategyBuilder.create().setSslContext(sslContext).buildClassic())
                    .setDefaultTlsConfig(
                        TlsConfig.custom()
                            .setHandshakeTimeout(io)
                            .setVersionPolicy(HttpVersionPolicy.FORCE_HTTP_1)
                            .build())
                    .setDefaultConnectionConfig(
                        ConnectionConfig.custom()
                            .setConnectTimeout(io)
                            .setSocketTimeout(io)
                            .build())
                    .build())
            .setConnectionReuseStrategy((request, response, context) -> false)
            .disableRedirectHandling()
            .disableAutomaticRetries()
            .disableCookieManagement()
            .disableAuthCaching()
            .disableContentCompression()
            .build();
  }

  @Override
  public TrelloResult check(TrelloCredentials credentials) {
    return get(ME, credentials, checkDeadline, HttpTrelloClient::account);
  }

  @Override
  public TrelloResult download(
      TrelloCredentials credentials, String url, OutputStream sink, Duration deadline) {
    URI uri = TrelloFileUrl.isTrelloFileUrl(url) ? parse(url) : null;
    if (uri == null || !allowed(uri)) {
      return new TrelloResult.NetworkError();
    }
    return get(uri, credentials, deadline, response -> copy(response, sink));
  }

  @Override
  public void close() {
    Closer.closeQuietly(client);
  }

  /** Lecture d'une réponse 200. */
  @FunctionalInterface
  private interface Success {
    TrelloResult read(ClassicHttpResponse response) throws IOException;
  }

  /** Un saut : résultat, ou adresse de la redirection. */
  private record Hop(@Nullable TrelloResult result, @Nullable URI next) {}

  private TrelloResult get(
      URI start, TrelloCredentials credentials, Duration budget, Success success) {
    if (hasControl(credentials.key()) || hasControl(credentials.token())) {
      return new TrelloResult.NetworkError();
    }
    long deadline = System.nanoTime() + budget.toNanos();
    URI uri = start;
    for (int redirects = 0; ; redirects++) {
      Hop hop = exchange(uri, credentials, deadline, success);
      TrelloResult result = hop.result();
      if (result != null) {
        return result;
      }
      URI next = hop.next();
      if (next == null || redirects == MAX_REDIRECTS || !allowed(next)) {
        return new TrelloResult.NetworkError();
      }
      uri = next;
    }
  }

  private Hop exchange(URI uri, TrelloCredentials credentials, long deadline, Success success) {
    long remaining = deadline - System.nanoTime();
    if (remaining <= 0) {
      return new Hop(new TrelloResult.Timeout(), null);
    }
    HttpGet request = new HttpGet(URI.create(uri.toASCIIString()));
    request.setConfig(
        RequestConfig.custom()
            // Juste après l'échéance, que le chien de garde fait respecter : un silence de 10 s
            // avant elle reste une erreur réseau.
            .setResponseTimeout(
                Timeout.ofNanoseconds(
                    Math.min(remaining + AFTER_DEADLINE.toNanos(), IO_TIMEOUT.toNanos())))
            .build());
    request.setHeader("User-Agent", "Taskora-Import/1.0");
    // Construit au dernier moment, porté par cette seule requête.
    request.setHeader(
        "Authorization",
        "OAuth oauth_consumer_key=\""
            + credentials.key()
            + "\", oauth_token=\""
            + credentials.token()
            + "\"");
    Thread watchdog = cancelAfter(request, remaining);
    ClassicHttpResponse response = null;
    try {
      response =
          client.executeOpen(
              new HttpHost("https", uri.getHost()), request, HttpClientContext.create());
      Hop hop = handle(uri, response, success);
      // Une coupure à l'échéance peut ressembler à une fin de flux.
      return System.nanoTime() - deadline >= 0 ? new Hop(new TrelloResult.Timeout(), null) : hop;
    } catch (IOException | RuntimeException e) {
      boolean late = System.nanoTime() - deadline >= 0;
      return new Hop(late ? new TrelloResult.Timeout() : new TrelloResult.NetworkError(), null);
    } finally {
      watchdog.interrupt();
      // Abandon avant fermeture : un corps non lu n'est jamais vidé.
      request.cancel();
      if (response != null) {
        Closer.closeQuietly(response);
      }
    }
  }

  private static Thread cancelAfter(HttpGet request, long nanos) {
    return Thread.ofVirtual()
        .start(() -> {
          try {
            Thread.sleep(Duration.ofNanos(nanos));
            request.cancel();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
  }

  private static Hop handle(URI uri, ClassicHttpResponse response, Success success)
      throws IOException {
    int status = response.getCode();
    if (REDIRECTS.contains(status)) {
      Header location = response.getFirstHeader("Location");
      URI target = location == null ? null : parse(location.getValue());
      return new Hop(null, target == null ? null : uri.resolve(target));
    }
    TrelloResult result =
        switch (status) {
          case 200 -> success.read(response);
          case 401 -> new TrelloResult.TokenRejected();
          case 404 -> new TrelloResult.NotFound();
          case 429 -> new TrelloResult.RateLimited(retryAfter(response));
          default -> new TrelloResult.Refused(status);
        };
    return new Hop(result, null);
  }

  /** {@code max(1, min(60, (int) (Retry-After ?: 10)))}. */
  private static int retryAfter(ClassicHttpResponse response) {
    Header header = response.getFirstHeader("Retry-After");
    String value = header == null ? null : header.getValue();
    if (value == null || value.isEmpty() || "0".equals(value)) {
      return 10;
    }
    Matcher leading = LEADING_INTEGER.matcher(value);
    int seconds = leading.find() ? Integer.parseInt(String.valueOf(leading.group(1))) : 0;
    return Math.clamp(seconds, 1, 60);
  }

  private static TrelloResult account(ClassicHttpResponse response) throws IOException {
    HttpEntity entity = response.getEntity();
    byte[] body = new byte[0];
    if (entity != null) {
      // Jamais fermé ici : la fermeture viderait le reste ; exchange annule puis ferme.
      body = entity.getContent().readNBytes(MAX_ACCOUNT_BYTES);
    }
    String fullName = "";
    String username = "";
    try {
      JsonNode me = JSON.readTree(body);
      fullName = text(me.get("fullName"));
      username = text(me.get("username"));
    } catch (JacksonException e) {
      // Corps illisible : chaînes vides, comme PHP.
    }
    return new TrelloResult.Checked(new TrelloAccount(fullName, username));
  }

  private static String text(@Nullable JsonNode node) {
    return node != null && node.isValueNode() && !node.isNull() ? node.asString() : "";
  }

  private static TrelloResult copy(ClassicHttpResponse response, OutputStream sink)
      throws IOException {
    HttpEntity entity = response.getEntity();
    if (entity == null) {
      return new TrelloResult.Downloaded(0);
    }
    if (entity.getContentLength() > MAX_FILE_BYTES) {
      return new TrelloResult.TooLarge();
    }
    byte[] buffer = new byte[64 * 1024];
    long total = 0;
    // Jamais fermé ici : la fermeture viderait le reste ; exchange annule puis ferme.
    InputStream in = entity.getContent();
    for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
      total += read;
      if (total > MAX_FILE_BYTES) {
        return new TrelloResult.TooLarge();
      }
      sink.write(buffer, 0, read);
    }
    return new TrelloResult.Downloaded(total);
  }

  /** HTTPS, hôte de la liste blanche, port implicite, sans informations d'utilisateur. */
  private static boolean allowed(URI uri) {
    String host = uri.getHost();
    return "https".equals(uri.getScheme())
        && host != null
        && ALLOWED_HOSTS.contains(host)
        && uri.getPort() == -1
        && uri.getRawUserInfo() == null;
  }

  private static @Nullable URI parse(String url) {
    if (hasControl(url)) {
      return null;
    }
    try {
      return new URI(url);
    } catch (URISyntaxException e) {
      return null;
    }
  }

  private static boolean hasControl(String value) {
    return value.chars().anyMatch(Character::isISOControl);
  }
}

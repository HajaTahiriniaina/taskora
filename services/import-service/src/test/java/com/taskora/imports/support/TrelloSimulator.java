package com.taskora.imports.support;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Trello simulé (SC-IMPORT-030, 031, 032) : WireMock en HTTPS dans la JVM (réponses ordinaires et
 * pannes) et un petit serveur HTTPS du JDK pour les flux longs sans {@code Content-Length} (URL de
 * fichier dont le dernier segment est le nombre d'octets, codage par blocs). Certificat généré à
 * l'exécution pour les seuls noms {@code trello.com} et {@code api.trello.com}. Le résolveur DNS de
 * test et le {@code SSLContext} sont fournis par le contexte de test ({@link Beans}) ou passés au
 * constructeur du client : aucune propriété d'exploitation ne les change, la liste blanche reste
 * active.
 *
 * <p>Tout nom inconnu du résolveur de test mène à un piège ({@link #tripwireConnections()}) : toute
 * connexion établie vers lui est comptée et prouve une sortie hors liste.
 */
public final class TrelloSimulator {
  public static final String TRELLO = "trello.com";
  public static final String API = "api.trello.com";

  /** Hôtes demandés au résolveur, dans l'ordre. */
  public static final List<String> RESOLVED = new CopyOnWriteArrayList<>();

  private static final String STORE_PASSWORD = "test-" + Sentinels.hex(12);
  private static final Path KEYSTORE = keystore();
  public static final WireMockServer SERVER = wireMock();
  private static final HttpsServer STREAMS = streams();
  private static final ServerSocket TRIPWIRE = tripwire();
  private static final AtomicInteger TRIPWIRE_HITS = new AtomicInteger();
  private static final AtomicLong STREAMED = new AtomicLong();
  private static final Pattern VARIANT =
      Pattern.compile("/(status|announced|header)(?:-(\\d+))?(?=/)");
  private static final Map<String, Integer> ROUTES = new ConcurrentHashMap<>();

  static {
    Thread t = new Thread(TrelloSimulator::acceptTripwire, "trello-tripwire");
    t.setDaemon(true);
    t.start();
  }

  private TrelloSimulator() {}

  /** Remet à zéro les stubs, les routes, les hôtes résolus et le piège. */
  public static void reset() {
    SERVER.resetAll();
    RESOLVED.clear();
    ROUTES.clear();
    TRIPWIRE_HITS.set(0);
    STREAMED.set(0);
  }

  /** Octets de corps que le serveur de flux longs a pu envoyer depuis le reset. */
  public static long streamedBytes() {
    return STREAMED.get();
  }

  /** Envoie un nom vers le serveur de flux longs au lieu de WireMock. */
  public static void routeToStreams(String host) {
    ROUTES.put(host, STREAMS.getAddress().getPort());
  }

  /** Connexions TCP reçues par le piège (hôtes hors liste). */
  public static int tripwireConnections() {
    return TRIPWIRE_HITS.get();
  }

  private static Path keystore() {
    try {
      Path dir = Files.createTempDirectory("import-tls-");
      Path store = dir.resolve("test.p12");
      Process p =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                  "-genkeypair",
                  "-alias",
                  "trello",
                  "-keyalg",
                  "EC",
                  "-groupname",
                  "secp256r1",
                  "-validity",
                  "2",
                  "-dname",
                  "CN=trello-de-test",
                  "-ext",
                  "SAN=dns:" + TRELLO + ",dns:" + API,
                  "-storetype",
                  "PKCS12",
                  "-keystore",
                  store.toString(),
                  "-storepass",
                  STORE_PASSWORD)
              .redirectErrorStream(true)
              .start();
      String out = new String(p.getInputStream().readAllBytes());
      if (!p.waitFor(Duration.ofMinutes(1)) || p.exitValue() != 0) {
        throw new IllegalStateException("keytool en échec : " + out);
      }
      return store;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static KeyStore loadStore() throws IOException, GeneralSecurityException {
    try (InputStream in = Files.newInputStream(KEYSTORE)) {
      KeyStore store = KeyStore.getInstance("PKCS12");
      store.load(in, STORE_PASSWORD.toCharArray());
      return store;
    }
  }

  private static WireMockServer wireMock() {
    WireMockServer server =
        new WireMockServer(
            options()
                .bindAddress("127.0.0.1")
                .httpDisabled(true)
                .dynamicHttpsPort()
                .keystorePath(KEYSTORE.toString())
                .keystoreType("PKCS12")
                .keystorePassword(STORE_PASSWORD)
                .keyManagerPassword(STORE_PASSWORD));
    server.start();
    return server;
  }

  private static HttpsServer streams() {
    try {
      KeyManagerFactory kmf =
          KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      kmf.init(loadStore(), STORE_PASSWORD.toCharArray());
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(kmf.getKeyManagers(), null, new SecureRandom());
      HttpsServer server =
          HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16);
      server.setHttpsConfigurator(new HttpsConfigurator(context));
      server.createContext(
          "/1/cards/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            long total = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
            // Variantes d'un segment : « status-404 », « announced » (longueur annoncée) et
            // « header-<octets> » (un en-tête de cette taille).
            Matcher variant = VARIANT.matcher(path);
            int status = 200;
            boolean announced = false;
            while (variant.find()) {
              switch (variant.group(1)) {
                case "status" -> status = Integer.parseInt(variant.group(2));
                case "header" ->
                    exchange
                        .getResponseHeaders()
                        .add("X-Long", "a".repeat(Integer.parseInt(variant.group(2))));
                default -> announced = true;
              }
            }
            // 0 : codage par blocs, aucune longueur annoncée
            exchange.sendResponseHeaders(status, announced ? total : 0);
            byte[] block = new byte[64 * 1024];
            try (OutputStream out = exchange.getResponseBody()) {
              for (long sent = 0; sent < total; ) {
                int n = (int) Math.min(block.length, total - sent);
                out.write(block, 0, n);
                sent += n;
                STREAMED.addAndGet(n);
              }
            } catch (IOException clientClosed) {
              // le client a coupé : attendu
            }
          });
      server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ServerSocket tripwire() {
    try {
      return new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void acceptTripwire() {
    while (!TRIPWIRE.isClosed()) {
      try (var socket = TRIPWIRE.accept()) {
        TRIPWIRE_HITS.incrementAndGet();
      } catch (IOException e) {
        return;
      }
    }
  }

  /** Résolveur de test : les deux hôtes de la liste blanche vers les serveurs locaux. */
  public static final class Resolver implements DnsResolver {
    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      return resolve(host, 443).stream()
          .map(InetSocketAddress::getAddress)
          .toArray(InetAddress[]::new);
    }

    @Override
    public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
      RESOLVED.add(host);
      InetAddress loopback = InetAddress.getByAddress(host, new byte[] {127, 0, 0, 1});
      return switch (host) {
        case TRELLO, API ->
            List.of(new InetSocketAddress(loopback, ROUTES.getOrDefault(host, SERVER.httpsPort())));
        default -> List.of(new InetSocketAddress(loopback, TRIPWIRE.getLocalPort()));
      };
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      return host;
    }
  }

  /** Contexte TLS qui ne fait confiance qu'au certificat de test. */
  public static SSLContext trustingContext() {
    try {
      KeyStore trust = KeyStore.getInstance("PKCS12");
      trust.load(null, null);
      trust.setCertificateEntry("trello", loadStore().getCertificate("trello"));
      TrustManagerFactory tmf =
          TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tmf.init(trust);
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(null, tmf.getTrustManagers(), new SecureRandom());
      return context;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Beans de test : ils priment sur ceux de production. */
  @TestConfiguration
  public static class Beans {
    @Bean
    @Primary
    DnsResolver testTrelloDnsResolver() {
      return new Resolver();
    }

    @Bean
    @Primary
    SSLContext testTrelloSslContext() {
      return trustingContext();
    }
  }
}

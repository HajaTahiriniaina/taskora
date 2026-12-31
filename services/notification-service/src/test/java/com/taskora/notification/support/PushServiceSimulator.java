package com.taskora.notification.support;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.notification.adapter.out.push.PublicAddressDnsResolver;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Services push simulés (SC-NOTIF-014) : WireMock en HTTPS dans la JVM, certificat généré à
 * l'exécution pour des hôtes de la liste blanche, et un résolveur DNS qui envoie ces hôtes vers
 * {@code 127.0.0.1}. Résolveur et {@code SSLContext} sont des beans d'une {@link TestConfiguration}
 * : aucune propriété d'exploitation ne les change, et la liste blanche reste active.
 *
 * <p>Un hôte par comportement de transport, le pool de connexions étant indexé par hôte.
 */
public final class PushServiceSimulator {
  /** Servi par WireMock. */
  public static final String FCM = "fcm.googleapis.com";

  /** Servi par WireMock. */
  public static final String APPLE = "web.push.apple.com";

  /** Servi par WireMock. */
  public static final String WINDOWS = "wns2-par02p.notify.windows.com";

  /** Aucun serveur sur le port : connexion refusée. */
  public static final String REFUSED = "android.googleapis.com";

  /** Résout vers une adresse privée : refusé par le filtre d'adresses réel. */
  public static final String PRIVATE = "updates.push.services.mozilla.com";

  /** Accepte la connexion TCP et ne répond jamais à la poignée de main TLS. */
  public static final String SILENT = "push.services.mozilla.com";

  /** Autorisé par la liste blanche mais absent du certificat : échec TLS. */
  public static final String BAD_CERTIFICATE = "autre.push.apple.com";

  /** Résolution DNS de 12 s, non interruptible, puis WireMock. */
  public static final String SLOW_DNS = "lent.push.apple.com";

  /** Comme {@link #SLOW_DNS} ; second hôte, le pool n'ouvrant que 4 connexions par hôte. */
  public static final String SLOW_DNS_BIS = "lent2.push.apple.com";

  /** Trois adresses muettes à la poignée de main TLS, puis WireMock. */
  public static final String SILENT_ADDRESSES = "muet.push.apple.com";

  /** Résolutions lentes terminées. */
  public static final AtomicInteger SLOW_RESOLUTIONS_DONE = new AtomicInteger();

  private static final Duration SLOW_DNS_DELAY = Duration.ofSeconds(12);

  private static final String STORE_PASSWORD = "test-" + Sentinels.hex(12);
  private static final Path KEYSTORE = keystore();

  /** Hôtes résolus par le client, dans l'ordre. */
  public static final List<String> RESOLVED = new CopyOnWriteArrayList<>();

  public static final WireMockServer SERVER = server();
  private static final ServerSocket SILENT_SOCKET = silent();
  private static final int CLOSED_PORT = closedPort();

  private PushServiceSimulator() {}

  private static Path keystore() {
    try {
      Path dir = Files.createTempDirectory("notif-tls-");
      Path store = dir.resolve("test.p12");
      String san =
          "SAN=dns:"
              + FCM
              + ",dns:"
              + APPLE
              + ",dns:"
              + WINDOWS
              + ",dns:"
              + REFUSED
              + ",dns:"
              + PRIVATE
              + ",dns:"
              + SILENT
              + ",dns:"
              + SLOW_DNS
              + ",dns:"
              + SLOW_DNS_BIS
              + ",dns:"
              + SILENT_ADDRESSES;
      Process p =
          new ProcessBuilder(
                  Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                  "-genkeypair",
                  "-alias",
                  "push",
                  "-keyalg",
                  "EC",
                  "-groupname",
                  "secp256r1",
                  "-validity",
                  "2",
                  "-dname",
                  "CN=service-push-de-test",
                  "-ext",
                  san,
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

  private static WireMockServer server() {
    WireMockServer server =
        new WireMockServer(
            options()
                .httpServerFactory(new ExactBodyServerFactory())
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

  private static ServerSocket silent() {
    try {
      return new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static int closedPort() {
    try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      return s.getLocalPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Attente réelle qu'une interruption n'abrège pas, comme la résolution système. */
  private static void stall() {
    long end = System.nanoTime() + SLOW_DNS_DELAY.toNanos();
    boolean interrupted = false;
    for (long left = end - System.nanoTime(); left > 0; left = end - System.nanoTime()) {
      LockSupport.parkNanos(left);
      interrupted |= Thread.interrupted();
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  /** Résolveur de test ; le port rendu remplace le 443 implicite de l'endpoint. */
  public static final class Resolver implements DnsResolver {
    private final PublicAddressDnsResolver realFilter =
        new PublicAddressDnsResolver(
            new DnsResolver() {
              @Override
              public InetAddress[] resolve(String host) throws UnknownHostException {
                return new InetAddress[] {InetAddress.getByName("10.0.0.7")};
              }

              @Override
              public String resolveCanonicalHostname(String host) {
                return host;
              }
            });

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
        case FCM, APPLE, WINDOWS, BAD_CERTIFICATE ->
            List.of(new InetSocketAddress(loopback, SERVER.httpsPort()));
        case REFUSED -> List.of(new InetSocketAddress(loopback, CLOSED_PORT));
        case SILENT -> List.of(new InetSocketAddress(loopback, SILENT_SOCKET.getLocalPort()));
        case SLOW_DNS, SLOW_DNS_BIS -> {
          stall();
          SLOW_RESOLUTIONS_DONE.incrementAndGet();
          yield List.of(new InetSocketAddress(loopback, SERVER.httpsPort()));
        }
        case SILENT_ADDRESSES -> {
          var mute = new InetSocketAddress(loopback, SILENT_SOCKET.getLocalPort());
          yield List.of(mute, mute, mute, new InetSocketAddress(loopback, SERVER.httpsPort()));
        }
        case PRIVATE -> {
          realFilter.resolve(host);
          throw new AssertionError("le filtre d'adresses devait refuser une adresse privée");
        }
        default -> throw new UnknownHostException("hôte de test inconnu");
      };
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      return host;
    }
  }

  private static SSLContext trustingContext() {
    try (InputStream in = Files.newInputStream(KEYSTORE)) {
      KeyStore store = KeyStore.getInstance("PKCS12");
      store.load(in, STORE_PASSWORD.toCharArray());
      KeyStore trust = KeyStore.getInstance("PKCS12");
      trust.load(null, null);
      trust.setCertificateEntry("push", store.getCertificate("push"));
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
    DnsResolver testPushDnsResolver() {
      return new Resolver();
    }

    @Bean
    @Primary
    SSLContext testPushSslContext() {
      return trustingContext();
    }
  }
}

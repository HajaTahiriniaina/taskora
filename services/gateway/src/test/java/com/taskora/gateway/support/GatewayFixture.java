package com.taskora.gateway.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Environnement jetable d'un test de la gateway : une paire de clés générée, un WireMock par
 * service et un fichier d'amonts au format de {@code taskora-upstream}. Les adresses des services
 * passent par les propriétés {@code gateway.services.*} ; les autres réglages sous les noms de
 * variables de G-ADR-9 (placeholders {@code ${GATEWAY_UPSTREAMS_FILE}} etc. de application.yml).
 */
public final class GatewayFixture {
  public static final String IDENTITY = "IDENTITY";
  public static final String BOARD = "BOARD";
  public static final String ATTACHMENT = "ATTACHMENT";
  public static final String NOTIFICATION = "NOTIFICATION";
  public static final String IMPORT = "IMPORT";

  /** Les cinq services, sous le nom de leur famille de routes. */
  public static final List<String> SERVICES =
      List.of(IDENTITY, BOARD, ATTACHMENT, NOTIFICATION, IMPORT);

  /** Délai de réponse des tests (la valeur de production est 300 s) : propriété de test courte. */
  public static final String TEST_RESPONSE_TIMEOUT = "1s";

  private static GatewayFixture shared;

  public final TestKeys keys = TestKeys.generate();
  public final TokenFactory tokens = new TokenFactory(keys);
  public final Path dir;
  public final Path publicKeyFile;
  public final Path upstreamsFile;

  /**
   * Un WireMock par service pour TOUTE la JVM, démarré à la première utilisation : un jeu par
   * fixture épuisait les fils natifs. Les tests s'exécutent l'un après l'autre.
   */
  private static final Map<String, WireMockServer> SERVERS = new LinkedHashMap<>();

  /** Adresses de services imposées par le test, à la place des WireMock. */
  private final Map<String, String> addresses;

  private final String responseTimeout;

  /** Fixture partagée par les tests qui ne modifient ni le fichier ni la configuration. */
  public static synchronized GatewayFixture shared() {
    if (shared == null) {
      shared = new GatewayFixture(Map.of(), TEST_RESPONSE_TIMEOUT);
    }
    return shared;
  }

  public static GatewayFixture create(Map<String, String> overrides) {
    return new GatewayFixture(overrides, TEST_RESPONSE_TIMEOUT);
  }

  public static GatewayFixture create(Map<String, String> overrides, String responseTimeout) {
    return new GatewayFixture(overrides, responseTimeout);
  }

  private GatewayFixture(Map<String, String> overrides, String responseTimeout) {
    this.addresses = Map.copyOf(overrides);
    this.responseTimeout = responseTimeout;
    try {
      this.dir = Files.createTempDirectory("gateway-test-");
      this.dir.toFile().deleteOnExit();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    this.publicKeyFile = TestKeys.write(dir, "jwt-public.pem", keys.publicPemText());
    this.upstreamsFile = dir.resolve("upstreams.conf");
    // Une fixture neuve part de journaux vides et des réponses par défaut.
    resetAll();
    writeUpstreams();
  }

  private static void stubDefault(String key, WireMockServer server) {
    server.stubFor(
        any(anyUrl())
            .atPriority(10)
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/plain")
                    .withHeader("X-Taskora-Backend", key)
                    .withBody(key)));
  }

  public WireMockServer server(String key) {
    return sharedServer(key);
  }

  public String hostPort(String key) {
    return "127.0.0.1:" + sharedServer(key).port();
  }

  private static synchronized WireMockServer sharedServer(String key) {
    if (!SERVICES.contains(key)) {
      throw new IllegalArgumentException("service inconnu : " + key);
    }
    if (SERVERS.isEmpty()) {
      Runtime.getRuntime().addShutdownHook(new Thread(GatewayFixture::stopAll));
    }
    return SERVERS.computeIfAbsent(
        key,
        k -> {
          WireMockServer server =
              new WireMockServer(
                  WireMockConfiguration.options()
                      // Boucle locale explicitement : sur macOS, un port attribué à une écoute
                      // générique peut déjà être pris sur 127.0.0.1 par un autre processus, qui
                      // recevrait alors les requêtes à sa place.
                      .bindAddress("127.0.0.1")
                      .dynamicPort()
                      .jettyAcceptors(1)
                      .containerThreads(14));
          server.start();
          stubDefault(k, server);
          return server;
        });
  }

  /** Remet les journaux à zéro et réinstalle la réponse par défaut de chaque amont. */
  public void resetAll() {
    SERVERS.forEach((key, server) -> {
      server.resetAll();
      stubDefault(key, server);
    });
  }

  public List<LoggedRequest> allRequests() {
    List<LoggedRequest> all = new ArrayList<>();
    SERVERS
        .values()
        .forEach(s ->
            all.addAll(
                s.findAll(
                    com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(anyUrl()))));
    return all;
  }

  public int totalHits() {
    return allRequests().size();
  }

  /** Contenu nominal du fichier d'amonts : les quatre lignes, limite de connexion coupée. */
  public String upstreamsContent() {
    return UpstreamsFiles.newFormat("off");
  }

  /** Réécrit le fichier d'amonts nominal (écriture atomique) et avance sa date de modification. */
  public void writeUpstreams() {
    writeRaw(upstreamsContent());
  }

  public void writeRaw(String content) {
    try {
      long previous =
          Files.exists(upstreamsFile) ? Files.getLastModifiedTime(upstreamsFile).toMillis() : 0;
      Path tmp = dir.resolve("upstreams.conf.tmp");
      Files.writeString(tmp, content);
      Files.setLastModifiedTime(
          tmp, FileTime.fromMillis(Math.max(previous + 2000, System.currentTimeMillis())));
      Files.move(
          tmp, upstreamsFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public void deleteUpstreamsFile() {
    try {
      Files.deleteIfExists(upstreamsFile);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public String bearer(String username) {
    return "Authorization: Bearer " + tokens.valid(username);
  }

  /** Adresse que ce test donne à la gateway pour un service. */
  public String address(String service) {
    // Pas de getOrDefault : un service remplacé ne doit pas démarrer de WireMock.
    return addresses.containsKey(service) ? addresses.get(service) : hostPort(service);
  }

  /** Réglages du test et adresses des cinq services. */
  public void register(DynamicPropertyRegistry registry) {
    registerWithDefaultAddresses(registry);
    for (String service : SERVICES) {
      registry.add(property(service), () -> address(service));
    }
  }

  /** Réglages du test seuls : les adresses sont celles d'application.yml. */
  public void registerWithDefaultAddresses(DynamicPropertyRegistry registry) {
    // La gateway de test écoute sur la boucle locale seulement, pour la même raison que WireMock.
    registry.add("server.address", () -> "127.0.0.1");
    registry.add("GATEWAY_UPSTREAMS_FILE", upstreamsFile::toString);
    registry.add("GATEWAY_UPSTREAMS_POLL", () -> "100ms");
    registry.add("GATEWAY_RESPONSE_TIMEOUT", () -> responseTimeout);
    registry.add("JWT_PUBLIC_KEY_PATH", publicKeyFile::toString);
  }

  /**
   * Arguments d'un démarrage par {@code SpringApplicationBuilder}, adresses des services comprises.
   * Des « properties » seraient écrasées par application.yml (port 8080).
   */
  public String[] arguments(Path file) {
    List<String> args = new ArrayList<>(List.of(argumentsWithDefaultAddresses(file)));
    for (String service : SERVICES) {
      args.add("--" + property(service) + "=" + address(service));
    }
    return args.toArray(String[]::new);
  }

  /** Les mêmes, sans les adresses : celles d'application.yml servent. */
  public String[] argumentsWithDefaultAddresses(Path file) {
    return new String[] {
      "--server.port=0",
      "--server.address=127.0.0.1",
      "--GATEWAY_UPSTREAMS_FILE=" + file,
      "--GATEWAY_UPSTREAMS_POLL=100ms",
      "--JWT_PUBLIC_KEY_PATH=" + publicKeyFile
    };
  }

  private static String property(String service) {
    return "gateway.services." + service.toLowerCase(java.util.Locale.ROOT);
  }

  private static synchronized void stopAll() {
    SERVERS
        .values()
        .forEach(s -> {
          if (s.isRunning()) {
            s.stop();
          }
        });
  }
}

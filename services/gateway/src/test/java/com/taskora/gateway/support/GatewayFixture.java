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
 * Environnement jetable d'un test de la gateway : une paire de clés générée, un WireMock par clé
 * d'amont (G-ADR-4) et un fichier d'amonts au format de {@code taskora-upstream} (une ligne par
 * clé). Les propriétés sont passées sous les noms de variables de G-ADR-9 (placeholders {@code
 * ${GATEWAY_UPSTREAMS_FILE}} etc. de application.yml).
 */
public final class GatewayFixture {
  /** Liste fermée des clés d'amont lues par la gateway (G-ADR-4). */
  public static final List<String> KEYS =
      List.of(
          "IDENTITY_UPSTREAM",
          "BOARD_T1_UPSTREAM",
          "BOARD_T2_UPSTREAM",
          "BOARD_T3_UPSTREAM",
          "BOARD_T4_UPSTREAM",
          "BOARD_T5_UPSTREAM",
          "ATTACHMENT_T1_UPSTREAM",
          "ATTACHMENT_T2_UPSTREAM",
          "ATTACHMENT_T3_UPSTREAM",
          "ATTACHMENT_T4_UPSTREAM",
          "NOTIFICATION_T1_UPSTREAM",
          "NOTIFICATION_T2_UPSTREAM",
          "NOTIFICATION_T3_UPSTREAM",
          "IMPORT_T1_UPSTREAM",
          "IMPORT_T2_UPSTREAM");

  /** Délai de réponse des tests (la valeur de production est 300 s) : propriété de test courte. */
  public static final String TEST_RESPONSE_TIMEOUT = "1s";

  private static GatewayFixture shared;

  public final TestKeys keys = TestKeys.generate();
  public final TokenFactory tokens = new TokenFactory(keys);
  public final Path dir;
  public final Path publicKeyFile;
  public final Path upstreamsFile;

  /**
   * Un WireMock par clé d'amont pour TOUTE la JVM, démarré à la première utilisation : un jeu par
   * fixture épuisait les fils natifs. Les tests s'exécutent l'un après l'autre.
   */
  private static final Map<String, WireMockServer> SERVERS = new LinkedHashMap<>();

  private final Map<String, String> initialOverrides;
  private final String responseTimeout;

  /** Fixture partagée par les tests qui ne modifient ni les amonts ni la configuration. */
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
    this.initialOverrides = Map.copyOf(overrides);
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
    writeUpstreams(initialOverrides);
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
    if (!KEYS.contains(key)) {
      throw new IllegalArgumentException("clé d'amont inconnue : " + key);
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

  /** Contenu du fichier d'amonts : une ligne par clé, comme {@code taskora-upstream render}. */
  public String upstreamsContent(Map<String, String> overrides) {
    StringBuilder sb = new StringBuilder();
    sb.append("# Géré par taskora-upstream (fixture de test)\n");
    for (String key : KEYS) {
      // Pas de getOrDefault : un amont remplacé ne doit pas démarrer de WireMock.
      String value = overrides.containsKey(key) ? overrides.get(key) : hostPort(key);
      sb.append("map \"\" $").append(nginxVariable(key)).append(" { default \"").append(value);
      sb.append("\"; }\n");
    }
    // Clés interprétées par nginx seulement (G-ADR-4) : la gateway doit les ignorer.
    sb.append("map \"\" $identity_write_freeze { default \"off\"; }\n");
    sb.append("map \"\" $trash_purge_owner { default \"api\"; }\n");
    return sb.toString();
  }

  static String nginxVariable(String key) {
    if ("IDENTITY_UPSTREAM".equals(key)) {
      return "upstream_identity";
    }
    // BOARD_T1_UPSTREAM → upstream_board_t1
    String[] p = key.split("_");
    return "upstream_"
        + p[0].toLowerCase(java.util.Locale.ROOT)
        + "_"
        + p[1].toLowerCase(java.util.Locale.ROOT);
  }

  /** Réécrit le fichier d'amonts (écriture atomique) et avance sa date de modification. */
  public void writeUpstreams(Map<String, String> overrides) {
    writeRaw(upstreamsContent(overrides));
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

  /** Propriétés sous les noms de variables de G-ADR-9 (+ interrupteur E9 de G-ADR-8 si fourni). */
  public void register(DynamicPropertyRegistry registry) {
    // La gateway de test écoute sur la boucle locale seulement, pour la même raison que WireMock.
    registry.add("server.address", () -> "127.0.0.1");
    registry.add("GATEWAY_UPSTREAMS_FILE", upstreamsFile::toString);
    registry.add("GATEWAY_UPSTREAMS_POLL", () -> "100ms");
    registry.add("GATEWAY_RESPONSE_TIMEOUT", () -> responseTimeout);
    registry.add("JWT_PUBLIC_KEY_PATH", publicKeyFile::toString);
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

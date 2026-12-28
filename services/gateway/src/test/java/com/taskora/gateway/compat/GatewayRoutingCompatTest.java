package com.taskora.gateway.compat;

import static com.taskora.gateway.compat.GatewayCompatStack.CLAIM;
import static com.taskora.gateway.compat.GatewayCompatStack.COUPURE;
import static com.taskora.gateway.compat.GatewayCompatStack.GATEWAY;
import static com.taskora.gateway.compat.GatewayCompatStack.GATEWAY_KEY;
import static com.taskora.gateway.compat.GatewayCompatStack.LEGACY;
import static com.taskora.gateway.compat.GatewayCompatStack.WEB;
import static com.taskora.gateway.compat.GatewayCompatStack.upstreams;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-GW-001, 003, 005, 006, 010, 020 et GD-2 à travers {@code web}, dans l'état où la passe a
 * trouvé la pile ({@code legacy} ou {@code gateway:8080}), rendu à la fin. L'amont est prouvé par
 * {@code X-Taskora-Backend} (absent : Symfony) et, pour identity, par la table {@code
 * identity.user_account}, où seul identity-service écrit les inscriptions. L'identifiant du compte
 * ne prouve rien : {@code taskora.user} reçoit ceux d'identity, et son AUTO_INCREMENT les suit.
 */
@Tag("compat")
class GatewayRoutingCompatTest {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Duration FOLLOWED = Duration.ofSeconds(5);

  private static Map<String, String> initial;
  private static String token;
  private static int board;
  private static int list;
  private static int card;
  private static int attachment;

  @BeforeAll
  static void data() {
    initial = upstreams();
    token = register().get("token").asString();
    board = created("/api/boards", "{\"title\":\"Routage\",\"withDefaults\":false}");
    list = created("/api/boards/" + board + "/lists", "{\"title\":\"Liste\"}");
    card = created("/api/lists/" + list + "/cards", "{\"title\":\"Carte\"}");
    attachment = upload(card);
  }

  @AfterAll
  static void restore() {
    if (initial == null) {
      return;
    }
    GatewayCompatStack.docker("start", GatewayCompatStack.container("gateway"));
    GatewayCompatStack.awaitHealthy("gateway");
    GatewayCompatStack.set(GATEWAY_KEY + "=" + initial.get(GATEWAY_KEY));
    assertThat(upstreams()).isEqualTo(initial);
  }

  /** Route de sonde d'une famille : clé d'amont, méthode, chemin. */
  private record Probe(String key, String method, String path) {}

  private static List<Probe> probes() {
    return List.of(
        new Probe("BOARD_T1_UPSTREAM", "GET", "/api/boards/" + board),
        new Probe("BOARD_T2_UPSTREAM", "GET", "/api/cards/" + card),
        new Probe("BOARD_T3_UPSTREAM", "DELETE", "/api/labels/999999999"),
        new Probe("BOARD_T4_UPSTREAM", "DELETE", "/api/comments/999999999"),
        new Probe("BOARD_T5_UPSTREAM", "DELETE", "/api/trash/cards/999999999"),
        new Probe("ATTACHMENT_T1_UPSTREAM", "GET", "/api/attachments/" + attachment + "/content"),
        new Probe("ATTACHMENT_T2_UPSTREAM", "GET", "/api/cards/" + card + "/attachments"),
        new Probe("ATTACHMENT_T3_UPSTREAM", "GET", "/api/attachments/" + attachment + "/preview"),
        new Probe("NOTIFICATION_T1_UPSTREAM", "GET", "/api/notifications"),
        new Probe("NOTIFICATION_T2_UPSTREAM", "GET", "/api/push"),
        new Probe("IMPORT_T1_UPSTREAM", "POST", "/api/import/trello/check"),
        new Probe("IMPORT_T2_UPSTREAM", "GET", "/api/boards/" + board + "/trello-files"));
  }

  /** Marqueur attendu d'une valeur d'amont : nom du service, {@code null} pour Symfony. */
  private static String marker(String upstream) {
    return "api:80".equals(upstream) ? null : upstream.substring(0, upstream.indexOf(':'));
  }

  private static String served(Probe p) {
    byte[] body = "POST".equals(p.method()) ? "{}".getBytes(StandardCharsets.UTF_8) : null;
    List<String> headers = new ArrayList<>(GatewayWire.bearer(token));
    if (body != null) {
      headers.add("Content-Type: application/json");
    }
    RawHttp.Response r = GatewayWire.send(WEB, p.method(), p.path(), headers, body, -1);
    assertThat(r.status()).as("%s %s", p.method(), p.path()).isLessThan(500);
    assertThat(r.status()).as("%s %s", p.method(), p.path()).isNotEqualTo(401);
    return r.header("X-Taskora-Backend");
  }

  @Test
  @DisplayName("SC-GW-001 chaque famille est servie par l'amont du fichier, limites comprises")
  void everyFamilyGoesToTheUpstreamOfTheFile() {
    Map<String, String> effective = upstreams();
    for (Probe p : probes()) {
      assertThat(served(p))
          .as("%s : %s %s", p.key(), p.method(), p.path())
          .isEqualTo(marker(effective.get(p.key())));
    }
    for (String limit :
        List.of("/api/notificationsX", "/api/pushX", "/api/boards/" + board + "/trello-files/x")) {
      assertThat(served(new Probe("", "GET", limit))).as(limit).isNull();
    }
    assertThat(served(new Probe("", "POST", "/api/attachments/" + attachment + "/content")))
        .as("POST /content reste sur Symfony")
        .isNull();
    assertThat(GatewayWire.get(WEB, "/api/health", null).status()).isEqualTo(200);
    assertThat(registerAndLocate().upstream())
        .as("inscription servie par l'amont d'identity du fichier")
        .isEqualTo(effective.get("IDENTITY_UPSTREAM"));
  }

  @Test
  @DisplayName("SC-GW-001 chaque tranche commutée seule est suivie en 5 s au plus, puis au retour")
  void eachSliceIsFollowedWithinFiveSeconds() {
    for (Probe p : probes()) {
      String service = initial.get(p.key());
      assertThat(service)
          .as("%s : la passe exige la tranche sur son service", p.key())
          .isNotEqualTo("api:80");
      // TRASH_PURGE_OWNER suit BOARD_T5_UPSTREAM dans la même commande (cohérence exigée).
      boolean purge = "BOARD_T5_UPSTREAM".equals(p.key());
      try {
        switchKey(p, "api:80", purge ? "TRASH_PURGE_OWNER=api" : null);
      } finally {
        switchKey(
            p, service, purge ? "TRASH_PURGE_OWNER=" + initial.get("TRASH_PURGE_OWNER") : null);
      }
    }
    String identity = initial.get("IDENTITY_UPSTREAM");
    assertThat(identity).isEqualTo("identity:8080");
    try {
      switchIdentity("api:80");
    } finally {
      switchIdentity(identity);
    }
    assertThat(upstreams()).isEqualTo(initial);
  }

  private static void switchKey(Probe p, String value, String also) {
    String assignment = p.key() + "=" + value;
    if (also == null) {
      GatewayCompatStack.set(assignment);
    } else {
      GatewayCompatStack.set(assignment, also);
    }
    awaitUpstream(
        assignment,
        value,
        () -> {
          String marker = served(p);
          return new Answer(marker == null ? "api:80" : marker + ":8080", System.nanoTime());
        });
  }

  private static void switchIdentity(String value) {
    String assignment = "IDENTITY_UPSTREAM=" + value;
    GatewayCompatStack.set(assignment);
    awaitUpstream(assignment, value, GatewayRoutingCompatTest::registerAndLocate);
  }

  /** Amont qui a répondu, et instant ({@code System.nanoTime}) de sa réponse. */
  private record Answer(String upstream, long at) {}

  /** Sonde toutes les 200 ms : l'amont attendu doit avoir répondu dans les 5 s qui suivent set. */
  private static void awaitUpstream(String assignment, String expected, Supplier<Answer> probe) {
    long start = System.nanoTime();
    while (true) {
      Answer answer = probe.get();
      Duration after = Duration.ofNanos(answer.at() - start);
      if (expected.equals(answer.upstream()) && after.compareTo(FOLLOWED) <= 0) {
        return;
      }
      assertThat(after)
          .as(
              "%s non suivi en 5 s : réponse de %s après %d ms",
              assignment, answer.upstream(), after.toMillis())
          .isLessThan(FOLLOWED);
      GatewayCompatStack.pause(200);
    }
  }

  /** Inscrit un compte neuf, puis cherche dans la base lequel des deux amonts l'a créé. */
  private static Answer registerAndLocate() {
    String email = "gw-routage-" + UUID.randomUUID() + "@exemple.test";
    register(email);
    long at = System.nanoTime();
    String count =
        GatewayCompatStack.docker(
            "exec",
            GatewayCompatStack.container("database"),
            "sh",
            "-c",
            "mariadb -uroot -p\"$MARIADB_ROOT_PASSWORD\" -N -B identity -e"
                + " \"SELECT COUNT(*) FROM user_account WHERE email = '"
                + email
                + "'\"");
    assertThat(count).as("comptes identity de cette inscription").isIn("0", "1");
    return new Answer("1".equals(count) ? "identity:8080" : "api:80", at);
  }

  @Test
  @DisplayName("SC-GW-003 401 Lexik et en-têtes TK-1 sans jeton ou avec un jeton invalide")
  void lexikUnauthorized() {
    for (String path : List.of("/api/me", "/api/boards", "/api/notifications", "/api/uploads")) {
      String method = "/api/uploads".equals(path) ? "POST" : "GET";
      RawHttp.Response none = GatewayWire.send(WEB, method, path, List.of(), null, -1);
      assertThat(none.status()).as(path).isEqualTo(401);
      assertThat(none.bodyText()).isEqualTo("{\"code\":401,\"message\":\"JWT Token not found\"}");
      assertThat(none.header("WWW-Authenticate")).isEqualTo("Bearer");
      assertThat(none.header("Content-Type")).isEqualTo("application/json");
      assertThat(none.header("Cache-Control")).isEqualTo("no-cache, private");
      RawHttp.Response bad =
          GatewayWire.send(WEB, method, path, GatewayWire.bearer("abc.def.ghi"), null, -1);
      assertThat(bad.bodyText()).isEqualTo("{\"code\":401,\"message\":\"Invalid JWT Token\"}");
    }
  }

  @Test
  @DisplayName("SC-GW-005 les en-têtes d'identité du client sont sans effet")
  void identityHeadersHaveNoEffect() {
    List<String> forged = new ArrayList<>(GatewayWire.bearer(token));
    forged.add("X-User-Id: 1");
    forged.add("X-Forwarded-User: admin@exemple.test");
    forged.add("X-Internal-Secret: valeur-de-test");
    for (String path : List.of("/api/me", "/api/boards/" + board)) {
      RawHttp.Response plain = GatewayWire.get(WEB, path, token);
      RawHttp.Response withHeaders = GatewayWire.send(WEB, "GET", path, forged, null, -1);
      assertThat(withHeaders.status()).isEqualTo(plain.status()).isEqualTo(200);
      assertThat(withHeaders.bodyText()).isEqualTo(plain.bodyText());
    }
  }

  @Test
  @DisplayName("SC-GW-006 aucun chemin interne n'est servi par web ni routé par la gateway")
  void internalPathsAreNeverRouted() {
    for (String path :
        List.of(
            "/internal/invitations/claim",
            "/internal/notifications",
            "/internal/storage/release",
            "/api/internal/imports/trello",
            "/api/%69nternal/imports/trello")) {
      for (String base : List.of(WEB, GATEWAY)) {
        RawHttp.Response r =
            GatewayWire.send(base, "POST", path, GatewayWire.bearer(token), null, 0);
        assertThat(r.status()).as("%s%s", base, path).isEqualTo(404);
        assertThat(r.header("X-Taskora-Backend")).as("%s%s", base, path).isNull();
      }
    }
  }

  @Test
  @DisplayName(
      "SC-GW-029 SC-GW-009 GD-2 service arrêté : 502, page de nginx en legacy, JSON par la gateway")
  void stoppedServiceGivesGd2() {
    Map<String, String> effective = upstreams();
    assertThat(effective.get("NOTIFICATION_T1_UPSTREAM")).isEqualTo("notification:8080");
    boolean gateway = COUPURE.equals(effective.get(GATEWAY_KEY));
    String notification = GatewayCompatStack.container("notification");
    GatewayCompatStack.docker("stop", notification);
    try {
      awaitNginxDnsExpiry();
      RawHttp.Response r = GatewayWire.get(WEB, "/api/notifications", token);
      assertThat(r.status()).isEqualTo(502);
      if (gateway) {
        assertThat(r.bodyText()).isEqualTo("{\"error\":\"Erreur interne du serveur.\"}");
        assertThat(r.header("Content-Type")).isEqualTo("application/json");
      } else {
        assertThat(r.header("Content-Type")).startsWith("text/html");
      }
      assertThat(GatewayWire.get(WEB, "/api/boards", token).status()).isEqualTo(200);
    } finally {
      GatewayCompatStack.docker("start", notification);
      GatewayCompatStack.awaitHealthy("notification");
    }
    GatewayCompatStack.await(
        "notification de nouveau servie",
        Duration.ofSeconds(30),
        () -> answers("/api/notifications") == 200);
  }

  @Test
  @DisplayName(
      "SC-GW-020 gateway arrêtée : 502 sans repli, le reste servi, web redémarre, legacy rétablit en 5 s")
  void stoppedGateway() {
    String gatewayId = GatewayCompatStack.container("gateway");
    String file =
        JSON.readTree(GatewayWire.get(WEB, "/api/cards/" + card + "/attachments", token).bodyText())
            .get(0)
            .get("url")
            .asString();
    GatewayCompatStack.set(GATEWAY_KEY + "=" + COUPURE);
    try {
      GatewayCompatStack.docker("stop", gatewayId);
      awaitNginxDnsExpiry();
      assertApiDownRestServed(file);
      GatewayCompatStack.docker("restart", GatewayCompatStack.container("web"));
      GatewayCompatStack.await("web redémarré", Duration.ofSeconds(60), () -> answers("/") == 200);
      assertApiDownRestServed(file);
      GatewayCompatStack.set(GATEWAY_KEY + "=" + LEGACY);
      GatewayCompatStack.await("retour à legacy", FOLLOWED, () -> answers("/api/boards") == 200);
      assertThat(
              GatewayCompatStack.run(
                      "exec",
                      GatewayCompatStack.container("web"),
                      "taskora-upstream",
                      "set",
                      GATEWAY_KEY + "=" + COUPURE)
                  .exit())
          .as("passage à la gateway refusé tant qu'elle est arrêtée")
          .isNotZero();
    } finally {
      GatewayCompatStack.docker("start", gatewayId);
      GatewayCompatStack.awaitHealthy("gateway");
      GatewayCompatStack.set(GATEWAY_KEY + "=" + initial.get(GATEWAY_KEY));
    }
  }

  /**
   * nginx garde l'adresse résolue 10 s ({@code resolver … valid=10s}) : attendre qu'elle expire.
   */
  private static void awaitNginxDnsExpiry() {
    GatewayCompatStack.pause(11_000);
  }

  private static void assertApiDownRestServed(String file) {
    for (String path : List.of("/api/me", "/api/boards", "/api/health", "/api/notifications")) {
      RawHttp.Response r = GatewayWire.get(WEB, path, token);
      assertThat(r.status()).as(path).isEqualTo(502);
      assertThat(r.header("X-Taskora-Backend")).as(path).isNull();
    }
    assertThat(GatewayWire.get(WEB, file, null).status()).as("/uploads").isEqualTo(200);
    assertThat(GatewayWire.get(WEB, "/", null).status()).as("accueil").isEqualTo(200);
    assertThat(GatewayWire.send(CLAIM, "GET", "/", List.of(), null, -1).status())
        .as("écoute 8088")
        .isEqualTo(404);
  }

  private static int answers(String path) {
    try {
      return GatewayWire.get(WEB, path, token).status();
    } catch (java.io.UncheckedIOException e) {
      return 0;
    }
  }

  @Test
  @DisplayName(
      "SC-GW-010 écrit sous legacy relu sous gateway et inversement, mêmes octets, 0 erreur 5xx")
  void dataSurvivesBothSwitches() {
    try {
      GatewayCompatStack.set(GATEWAY_KEY + "=" + LEGACY);
      Written legacy = write("sous legacy");
      switchUnderLoad(COUPURE);
      legacy.assertSameBytes();
      Written gateway = write("sous gateway");
      switchUnderLoad(LEGACY);
      gateway.assertSameBytes();
      legacy.assertSameBytes();
    } finally {
      GatewayCompatStack.set(GATEWAY_KEY + "=" + initial.get(GATEWAY_KEY));
    }
  }

  /** Commute pendant des sondes (10/s) : aucune 5xx, au plus 5 sans réponse par route. */
  private static void switchUnderLoad(String value) {
    List<String> routes =
        List.of("/api/me", "/api/boards/" + board, "/api/notifications", "/api/health");
    for (String route : routes) {
      AtomicBoolean done = new AtomicBoolean();
      AtomicInteger errors = new AtomicInteger();
      AtomicInteger silent = new AtomicInteger();
      Thread probe =
          Thread.ofVirtual()
              .start(() -> {
                while (!done.get()) {
                  int status = answers(route);
                  if (status == 0) {
                    silent.incrementAndGet();
                  } else if (status >= 500) {
                    errors.incrementAndGet();
                  }
                  GatewayCompatStack.pause(100);
                }
              });
      // La première route voit la commutation demandée ; les suivantes, un aller et retour.
      GatewayCompatStack.set(GATEWAY_KEY + "=" + (LEGACY.equals(value) ? COUPURE : LEGACY));
      GatewayCompatStack.set(GATEWAY_KEY + "=" + value);
      GatewayCompatStack.pause(1_000);
      done.set(true);
      join(probe);
      assertThat(errors.get()).as("5xx sur %s", route).isZero();
      assertThat(silent.get()).as("sans réponse sur %s", route).isLessThanOrEqualTo(5);
    }
  }

  private static void join(Thread thread) {
    try {
      thread.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrompu", e);
    }
  }

  /** Données écrites, et les octets lus juste après. */
  private record Written(Map<String, byte[]> reads) {
    void assertSameBytes() {
      reads.forEach((path, bytes) -> {
        RawHttp.Response r = GatewayWire.get(WEB, path, token);
        assertThat(r.status()).as(path).isEqualTo(200);
        assertThat(r.body()).as(path).isEqualTo(bytes);
      });
    }
  }

  private static Written write(String title) {
    int writtenCard =
        created("/api/lists/" + list + "/cards", "{\"title\":\"Écrite " + title + " é/\"}");
    created("/api/cards/" + writtenCard + "/comments", "{\"content\":\"" + title + "\"}");
    int file = upload(writtenCard);
    Map<String, byte[]> reads = new java.util.LinkedHashMap<>();
    for (String path :
        List.of(
            "/api/cards/" + writtenCard,
            "/api/cards/" + writtenCard + "/attachments",
            "/api/attachments/" + file + "/content")) {
      RawHttp.Response r = GatewayWire.get(WEB, path, token);
      assertThat(r.status()).as(path).isEqualTo(200);
      reads.put(path, r.body());
    }
    return new Written(reads);
  }

  private static JsonNode register() {
    return register("gw-routage-" + UUID.randomUUID() + "@exemple.test");
  }

  private static JsonNode register(String email) {
    RawHttp.Response r =
        post(
            "/api/auth/register",
            "{\"name\":\"Routage\",\"email\":\""
                + email
                + "\",\"password\":\"motdepasse-"
                + UUID.randomUUID()
                + "\"}",
            null);
    assertThat(r.status()).as("inscription").isEqualTo(201);
    return JSON.readTree(r.bodyText());
  }

  private static RawHttp.Response post(String path, String json, String bearer) {
    List<String> headers = new ArrayList<>(GatewayWire.bearer(bearer));
    headers.add("Content-Type: application/json");
    return GatewayWire.send(WEB, "POST", path, headers, json.getBytes(StandardCharsets.UTF_8), -1);
  }

  private static int created(String path, String json) {
    RawHttp.Response r = post(path, json, token);
    assertThat(r.status()).as("%s : %s", path, r.bodyText()).isEqualTo(201);
    return JSON.readTree(r.bodyText()).get("id").asInt();
  }

  private static int upload(int onCard) {
    String boundary = "gwroutingboundary";
    java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
    body.writeBytes(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"r.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    body.writeBytes(MirrorCorpus.png());
    body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    List<String> headers = new ArrayList<>(GatewayWire.bearer(token));
    headers.add("Content-Type: multipart/form-data; boundary=" + boundary);
    RawHttp.Response r =
        GatewayWire.send(
            WEB, "POST", "/api/cards/" + onCard + "/attachments", headers, body.toByteArray(), -1);
    assertThat(r.status()).as(r.bodyText()).isEqualTo(201);
    return JSON.readTree(r.bodyText()).get("id").asInt();
  }
}

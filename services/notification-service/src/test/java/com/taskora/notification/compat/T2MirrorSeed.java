package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.HOST;
import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static com.taskora.notification.compat.NotifCompatStack.lit;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Corpus de miroir de T2 (ordre de travail §3.2, contrat {@code x-tranches.T2.mirror}) : comptes et
 * abonnements semés <b>par l'API Symfony</b> (un navigateur pour Alice, deux pour Bob), puis
 * ajustés par JDBC root de la pile jetable : ex aequo à la seconde, heure ambiguë d'octobre, {@code
 * last_success_at} posé, {@code device} nul.
 *
 * <p>Chaque requête qui écrit est jouée sur une copie <b>identique</b> des données (lignes
 * rétablies avec leurs identifiants avant chaque côté). Chaque cas est soit <b>comparé</b> (réponse
 * et état de la table), soit rattaché à une divergence nommée de {@link #INTENTIONAL_DIVERGENCES}.
 * {@code POST /api/push/test} n'est joué sur un abonnement existant que dans le cas N-DV-9, et
 * seulement si Symfony annonce {@code configured: false}.
 */
final class T2MirrorSeed {
  static final Set<String> INTENTIONAL_DIVERGENCES =
      Set.of(
          "EN5", // valeur non chaîne : message 400 du champ (D-NOTIF-7 = a)
          "EN6", // ancrage \z : saut de ligne final refusé (D-NOTIF-7 = a)
          "EN7", // abonnements concurrents : 201 pour tous (D-NOTIF-7 = a)
          "U13", // corps non objet : 400 JSON invalide. (D-NOTIF-7 = a)
          "N-DV-1", // port :0 ou vide, informations d'utilisateur (N-ADR-5)
          "N-DV-2", // endpoint non URI RFC 3986 ASCII (N-ADR-5)
          "N-DV-3", // hôte lu différemment par les deux analyseurs (N-ADR-5)
          "N-DV-6", // device non chaîne : null (Paul, 16/12/2026)
          "N-DV-8", // ex aequo : created_at DESC, id DESC (R-N8)
          "N-DV-9", // test push sans VAPID : 400 au lieu de 500 (Paul, 16/12/2026)
          "N-DV-10"); // chemin inconnu, id hors \d+ ou non canonique (Paul, 16/12/2026)

  static final String ENDPOINT_MESSAGE = "Service de notification du navigateur non reconnu.";
  static final String KEYS_MESSAGE = "Clés de notification invalides.";
  static final String JSON_MESSAGE = "JSON invalide.";
  static final String DEVICE_NOT_FOUND = "Appareil introuvable.";
  static final String NOT_SUBSCRIBED = "Ce navigateur n’est pas abonné aux notifications.";
  static final String REFUSED = "Le service de notification du navigateur a refusé le message.";

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9]+)}");
  private static final String RUN = UUID.randomUUID().toString().replace("-", "");

  /** Vrai dans la passe A2-VAPID ({@code -Dcompat.vapid=on}). */
  static boolean vapidOn() {
    return "on".equals(System.getProperty("compat.vapid", "off"));
  }

  // ---------------------------------------------------------------- attendus des divergences

  interface Check {
    boolean test(String raw, JsonNode json);
  }

  record Expect(int status, String what, Check check) {}

  /**
   * Réponses admises de Symfony et réponse du contrat pour notification-service.
   *
   * @param reference divergence nommée
   * @param symfony réponses admises de Symfony
   * @param service réponse de notification-service
   */
  record Rule(String reference, List<Expect> symfony, Expect service) {}

  static Expect error(int status, String message) {
    return new Expect(
        status,
        status + " " + message,
        (raw, json) ->
            json != null && json.size() == 1 && message.equals(json.path("error").asString()));
  }

  static final Expect CREATED =
      new Expect(
          201,
          "201 {id}",
          (raw, json) -> json != null && json.size() == 1 && json.path("id").asInt(0) > 0);
  static final Expect NO_CONTENT = new Expect(204, "204 sans corps", (raw, json) -> raw.isEmpty());
  static final Expect SF_500 = new Expect(500, "500", (raw, json) -> true);
  static final Expect SF_NO_ROUTE =
      new Expect(
          404,
          "404 No route found for …",
          (raw, json) ->
              json != null && json.path("error").asString().startsWith("No route found for \""));

  static final Rule EN5_ENDPOINT =
      new Rule("EN5", List.of(error(400, ENDPOINT_MESSAGE), SF_500), error(400, ENDPOINT_MESSAGE));
  static final Rule EN5_KEYS =
      new Rule("EN5", List.of(CREATED, error(400, KEYS_MESSAGE), SF_500), error(400, KEYS_MESSAGE));
  static final Rule EN6_KEYS = new Rule("EN6", List.of(CREATED), error(400, KEYS_MESSAGE));
  static final Rule EN6_ENDPOINT = new Rule("EN6", List.of(CREATED), error(400, ENDPOINT_MESSAGE));
  static final Rule EN7 = new Rule("EN7", List.of(CREATED, SF_500), CREATED);
  static final Rule U13_SUBSCRIBE =
      new Rule("U13", List.of(error(400, ENDPOINT_MESSAGE)), error(400, JSON_MESSAGE));
  static final Rule U13_UNSUBSCRIBE =
      new Rule("U13", List.of(NO_CONTENT), error(400, JSON_MESSAGE));
  static final Rule U13_TEST =
      new Rule("U13", List.of(error(404, NOT_SUBSCRIBED)), error(400, JSON_MESSAGE));
  static final Rule NDV1 = new Rule("N-DV-1", List.of(CREATED), error(400, ENDPOINT_MESSAGE));
  static final Rule NDV2 = new Rule("N-DV-2", List.of(CREATED), error(400, ENDPOINT_MESSAGE));
  static final Rule NDV3 = new Rule("N-DV-3", List.of(CREATED), error(400, ENDPOINT_MESSAGE));
  static final Rule NDV6 = new Rule("N-DV-6", List.of(CREATED), CREATED);
  static final Rule NDV8 = new Rule("N-DV-8", List.of(), null);
  static final Rule NDV9 = new Rule("N-DV-9", List.of(SF_500), error(400, REFUSED));
  static final Rule NDV10_DEVICE =
      new Rule("N-DV-10", List.of(SF_NO_ROUTE), error(404, DEVICE_NOT_FOUND));
  static final Rule NDV10_PADDED =
      new Rule("N-DV-10", List.of(NO_CONTENT), error(404, DEVICE_NOT_FOUND));
  static final Rule NDV10_PATH =
      new Rule("N-DV-10", List.of(SF_NO_ROUTE), error(404, "Ressource introuvable."));

  // ---------------------------------------------------------------- corpus symbolique

  /**
   * Cas du corpus.
   *
   * @param label libellé
   * @param method méthode
   * @param path chemin, repères entre accolades
   * @param as {@code alice}, {@code bob}, {@code dan}, {@code none}, {@code bad}, {@code basic},
   *     {@code empty}
   * @param body corps brut avec repères, ou nul
   * @param rule divergence nommée et ses attendus, ou nul si le cas est comparé
   */
  record Case(String label, String method, String path, String as, String body, Rule rule) {
    boolean compared() {
      return rule == null;
    }

    String divergence() {
      return rule == null ? null : rule.reference();
    }

    boolean mutates() {
      return "POST".equals(method) || "DELETE".equals(method);
    }

    boolean testsAnExistingSubscriptionOfItsAccount() {
      return "/api/push/test".equals(path)
          && "POST".equals(method)
          && body != null
          && (("bob".equals(as) && body.contains("{bobEndpoint}"))
              || ("alice".equals(as) && body.contains("{aliceEndpoint}")));
    }
  }

  private static final String P = "/api/push";
  private static final String S = "/api/push/subscriptions";
  private static final String T = "/api/push/test";
  private static final String D = "/api/push/devices/";

  private static Case c(String label, String method, String path, String as) {
    return new Case(label, method, path, as, null, null);
  }

  private static Case b(String label, String method, String path, String as, String body) {
    return new Case(label, method, path, as, body, null);
  }

  private static Case d(
      String label, String method, String path, String as, String body, Rule rule) {
    return new Case(label, method, path, as, body, rule);
  }

  private static String sub(String endpoint) {
    return sub(endpoint, "\"{p256dh}\"", "\"{auth}\"", "\"Navigateur miroir\"");
  }

  private static String sub(String endpoint, String p256dh, String auth, String device) {
    return "{\"endpoint\":\""
        + endpoint
        + "\",\"keys\":{\"p256dh\":"
        + p256dh
        + ",\"auth\":"
        + auth
        + "},\"device\":"
        + device
        + "}";
  }

  private static String ep(String endpoint) {
    return "{\"endpoint\":\"" + endpoint + "\"}";
  }

  private static final String FRESH = "https://fcm.googleapis.com/fcm/send/t2-compat-{run}-neuf";
  private static final String FCM = "https://fcm.googleapis.com/fcm/send/t2-compat-{run}-";

  /** Corpus complet, sans pile. */
  static List<Case> corpus() {
    List<Case> k = new ArrayList<>();
    // lectures
    k.add(c("GET Alice (octobre ambigu, last_success_at)", "GET", P, "alice"));
    k.add(d("GET Bob (ex aequo, device NULL)", "GET", P, "bob", null, NDV8));
    k.add(c("GET sans appareil", "GET", P, "dan"));
    k.add(c("HEAD Alice", "HEAD", P, "alice"));
    k.add(c("GET barre finale", "GET", P + "/", "alice"));
    k.add(c("401 GET barre finale sans jeton", "GET", P + "/", "none"));
    // authentification
    k.add(c("401 GET sans jeton", "GET", P, "none"));
    k.add(c("401 GET jeton invalide", "GET", P, "bad"));
    k.add(c("401 GET Basic", "GET", P, "basic"));
    k.add(c("401 GET Bearer vide", "GET", P, "empty"));
    k.add(b("401 POST abonnement sans jeton", "POST", S, "none", sub(FRESH)));
    k.add(b("401 DELETE abonnement sans jeton", "DELETE", S, "none", ep("{bobEndpoint}")));
    k.add(c("401 DELETE appareil sans jeton", "DELETE", D + "{bobDevice}", "none"));
    k.add(b("401 POST test sans jeton", "POST", T, "none", ep(FRESH)));
    // abonnement
    k.add(b("POST abonnement neuf", "POST", S, "bob", sub(FRESH)));
    k.add(b("POST abonnement connu", "POST", S, "bob", sub("{bobEndpoint}")));
    k.add(b("POST abonnement connu d'un autre compte", "POST", S, "bob", sub("{aliceEndpoint}")));
    k.add(
        b(
            "POST device rogné",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "\"{auth}\"", "\"   Safari   \"")));
    k.add(
        b(
            "POST device « 0 »",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "\"{auth}\"", "\"0\"")));
    k.add(d("EN7 deux abonnements en parallèle", "POST", S, "bob", sub(FCM + "parallele"), EN7));
    // SC-PUSH-002
    k.add(b("002 http", "POST", S, "bob", sub("http://fcm.googleapis.com/t2-compat-{run}")));
    k.add(
        b(
            "002 port 8443",
            "POST",
            S,
            "bob",
            sub("https://fcm.googleapis.com:8443/t2-compat-{run}")));
    k.add(
        b(
            "002 utilisateur",
            "POST",
            S,
            "bob",
            sub("https://user@fcm.googleapis.com/t2-compat-{run}")));
    k.add(
        b("002 169.254.169.254", "POST", S, "bob", sub("https://169.254.169.254/t2-compat-{run}")));
    k.add(
        b(
            "002 evil.com/fcm",
            "POST",
            S,
            "bob",
            sub("https://evil.com/fcm.googleapis.com/t2-compat")));
    k.add(
        b(
            "002 fcm.evil.com",
            "POST",
            S,
            "bob",
            sub("https://fcm.googleapis.com.evil.com/t2-compat")));
    k.add(b("002 plus de 2000 octets", "POST", S, "bob", sub(FCM + "a".repeat(2_000))));
    k.add(
        d(
            "N-DV-1 port :0",
            "POST",
            S,
            "bob",
            sub("https://fcm.googleapis.com:0/t2-compat-{run}"),
            NDV1));
    k.add(
        d(
            "N-DV-1 port vide",
            "POST",
            S,
            "bob",
            sub("https://fcm.googleapis.com:/t2-compat-{run}"),
            NDV1));
    k.add(
        d(
            "N-DV-1 @ vide",
            "POST",
            S,
            "bob",
            sub("https://@fcm.googleapis.com/t2-compat-{run}"),
            NDV1));
    k.add(d("N-DV-2 contrôle", "POST", S, "bob", sub(FCM + "a\\u0001b"), NDV2));
    k.add(d("N-DV-2 espace", "POST", S, "bob", sub(FCM + "a b"), NDV2));
    k.add(d("N-DV-2 non-ASCII", "POST", S, "bob", sub(FCM + "\\u00e9"), NDV2));
    k.add(
        d(
            "N-DV-3 hôte -a",
            "POST",
            S,
            "bob",
            sub("https://-a.push.apple.com/t2-compat-{run}"),
            NDV3));
    // SC-PUSH-003
    k.add(
        b(
            "003 p256dh court",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"AAAAAAAAAA\"", "\"{auth}\"", "null")));
    k.add(
        b(
            "003 p256dh avec +",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"+{p256dh}\"", "\"{auth}\"", "null")));
    k.add(
        b(
            "003 p256dh avec /",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"/{p256dh}\"", "\"{auth}\"", "null")));
    k.add(b("003 auth de 7", "POST", S, "bob", sub(FRESH, "\"{p256dh}\"", "\"AAAAAAA\"", "null")));
    k.add(
        b(
            "003 endpoint et clés invalides",
            "POST",
            S,
            "bob",
            sub("https://evil.com/x", "\"A\"", "\"B\"", "null")));
    // valeurs non chaînes
    k.add(b("endpoint nombre", "POST", S, "bob", "{\"endpoint\":12}"));
    k.add(b("endpoint true", "POST", S, "bob", "{\"endpoint\":true}"));
    k.add(b("endpoint null", "POST", S, "bob", "{\"endpoint\":null}"));
    k.add(d("EN5 endpoint tableau", "POST", S, "bob", "{\"endpoint\":[]}", EN5_ENDPOINT));
    k.add(d("EN5 endpoint objet", "POST", S, "bob", "{\"endpoint\":{}}", EN5_ENDPOINT));
    k.add(
        d(
            "EN5 keys chaîne",
            "POST",
            S,
            "bob",
            "{\"endpoint\":\"" + FRESH + "\",\"keys\":\"x\"}",
            EN5_KEYS));
    k.add(
        d(
            "EN5 keys tableau",
            "POST",
            S,
            "bob",
            "{\"endpoint\":\"" + FRESH + "\",\"keys\":[]}",
            EN5_KEYS));
    k.add(
        d(
            "EN5 p256dh nombre",
            "POST",
            S,
            "bob",
            sub(FRESH, "-1234567890123456789", "\"{auth}\"", "null"),
            EN5_KEYS));
    k.add(
        d(
            "EN5 auth nombre",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "12345678", "null"),
            EN5_KEYS));
    k.add(
        d(
            "EN6 p256dh \\n",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\\n\"", "\"{auth}\"", "null"),
            EN6_KEYS));
    k.add(
        d(
            "EN6 auth \\n",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "\"{auth}\\n\"", "null"),
            EN6_KEYS));
    k.add(d("EN6 chemin \\n", "POST", S, "bob", sub(FRESH + "\\n"), EN6_ENDPOINT));
    k.add(
        d(
            "N-DV-6 device 12",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "\"{auth}\"", "12"),
            NDV6));
    k.add(
        d(
            "N-DV-6 device true",
            "POST",
            S,
            "bob",
            sub(FRESH, "\"{p256dh}\"", "\"{auth}\"", "true"),
            NDV6));
    // corps
    k.add(c("POST abonnement corps vide", "POST", S, "bob"));
    k.add(b("POST abonnement corps chaîne", "POST", S, "bob", "\"x\""));
    k.add(b("POST abonnement JSON invalide", "POST", S, "bob", "{pas du json"));
    k.add(b("POST abonnement corps null", "POST", S, "bob", "null"));
    k.add(d("U13 POST abonnement corps []", "POST", S, "bob", "[]", U13_SUBSCRIBE));
    // désabonnement
    k.add(b("DELETE abonnement sien", "DELETE", S, "bob", ep("{bobEndpoint}")));
    k.add(b("DELETE abonnement d'un autre", "DELETE", S, "bob", ep("{aliceEndpoint}")));
    k.add(b("DELETE abonnement inconnu", "DELETE", S, "bob", ep(FCM + "inconnu")));
    k.add(b("DELETE abonnement endpoint absent", "DELETE", S, "bob", "{}"));
    k.add(c("DELETE abonnement corps vide", "DELETE", S, "bob"));
    k.add(b("DELETE abonnement corps chaîne", "DELETE", S, "bob", "\"x\""));
    k.add(d("U13 DELETE abonnement corps []", "DELETE", S, "bob", "[]", U13_UNSUBSCRIBE));
    // retrait
    k.add(c("DELETE appareil sien", "DELETE", D + "{bobDevice}", "bob"));
    k.add(c("DELETE appareil d'un autre", "DELETE", D + "{aliceDevice}", "bob"));
    k.add(c("DELETE appareil inexistant", "DELETE", D + "{missing}", "bob"));
    k.add(c("DELETE appareil 0", "DELETE", D + "0", "bob"));
    k.add(d("N-DV-10 DELETE appareil abc", "DELETE", D + "abc", "bob", null, NDV10_DEVICE));
    k.add(
        d(
            "N-DV-10 DELETE appareil 06",
            "DELETE",
            D + "0{aliceDevice}",
            "alice",
            null,
            NDV10_PADDED));
    k.add(d("N-DV-10 GET /api/push/zz", "GET", P + "/zz", "bob", null, NDV10_PATH));
    k.add(d("N-DV-10 DELETE devices/x/y", "DELETE", D + "{bobDevice}/x", "bob", null, NDV10_PATH));
    // notification de test : jamais sur un abonnement existant, sauf N-DV-9 (VAPID absent)
    k.add(b("POST test endpoint inconnu", "POST", T, "bob", ep(FCM + "inconnu")));
    k.add(b("POST test endpoint d'un autre", "POST", T, "bob", ep("{aliceEndpoint}")));
    k.add(b("POST test corps chaîne", "POST", T, "bob", "\"x\""));
    k.add(b("POST test JSON invalide", "POST", T, "bob", "{pas du json"));
    k.add(d("U13 POST test corps []", "POST", T, "bob", "[]", U13_TEST));
    k.add(d("N-DV-9 POST test sien sans VAPID", "POST", T, "bob", ep("{bobEndpoint}"), NDV9));
    // méthodes
    k.add(c("405 PUT /api/push", "PUT", P, "bob"));
    k.add(c("405 POST /api/push", "POST", P, "bob"));
    k.add(c("405 GET subscriptions", "GET", S, "bob"));
    k.add(c("405 GET subscriptions sans jeton", "GET", S, "none"));
    k.add(c("405 GET test", "GET", T, "bob"));
    k.add(c("405 GET devices/id", "GET", D + "{bobDevice}", "bob"));
    k.add(c("405 POST devices/id", "POST", D + "{bobDevice}", "bob"));
    k.add(c("405 HEAD test", "HEAD", T, "bob"));
    return List.copyOf(k);
  }

  /** Cas exécutables dans la passe courante : N-DV-9 n'est joué que sans VAPID. */
  static List<Case> runnable() {
    return corpus().stream().filter(k -> !(vapidOn() && "N-DV-9".equals(k.divergence()))).toList();
  }

  // ---------------------------------------------------------------- semis sur la pile

  Account alice;
  Account bob;
  Account dan;
  final Map<String, String> values = new LinkedHashMap<>();
  private final List<String> snapshot = new ArrayList<>();
  private String owned;

  static T2MirrorSeed seed() {
    T2MirrorSeed s = new T2MirrorSeed();
    s.alice = NotifCompatStack.register("Alice Miroir T2");
    s.bob = NotifCompatStack.register("Bob Miroir T2");
    s.dan = NotifCompatStack.register("Dan Miroir T2");
    s.owned = "user_id IN (" + s.alice.id() + "," + s.bob.id() + "," + s.dan.id() + ")";
    s.values.put("run", RUN);
    s.values.put("p256dh", "B".repeat(87));
    s.values.put("auth", "C".repeat(22));
    s.values.put(
        "aliceEndpoint", "https://fcm.googleapis.com/fcm/send/t2-compat-" + RUN + "-alice");
    s.values.put("bobEndpoint", "https://fcm.googleapis.com/fcm/send/t2-compat-" + RUN + "-bob-1");
    int aliceDevice = s.subscribeBySymfony(s.alice, s.values.get("aliceEndpoint"));
    int bobDevice = s.subscribeBySymfony(s.bob, s.values.get("bobEndpoint"));
    int bobSecond =
        s.subscribeBySymfony(
            s.bob, "https://fcm.googleapis.com/fcm/send/t2-compat-" + RUN + "-bob-2");
    s.values.put("aliceDevice", String.valueOf(aliceDevice));
    s.values.put("bobDevice", String.valueOf(bobDevice));
    s.values.put("missing", "2000000000");
    NotifCompatStack.exec(
        "UPDATE taskora.push_subscription SET created_at = '2026-10-25 02:30:00', last_success_at ="
            + " '2026-07-01 12:00:00' WHERE id = "
            + aliceDevice,
        "UPDATE taskora.push_subscription SET created_at = '2026-12-01 10:00:00' WHERE id IN ("
            + bobDevice
            + ","
            + bobSecond
            + ")",
        "UPDATE taskora.push_subscription SET device = NULL WHERE id = " + bobSecond);
    s.takeSnapshot();
    return s;
  }

  private int subscribeBySymfony(Account account, String endpoint) {
    String body =
        "{\"endpoint\":\""
            + endpoint
            + "\",\"keys\":{\"p256dh\":\""
            + values.get("p256dh")
            + "\",\"auth\":\""
            + values.get("auth")
            + "\"},\"device\":\"Navigateur semé\"}";
    Response r = as(SYMFONY, account).contentType("application/json").body(body).post(S);
    assertThat(r.statusCode()).as("abonnement semé par Symfony").isEqualTo(201);
    var node = NotifCompatStack.json(r).path("id");
    assertThat(node.canConvertToInt() && node.asInt() > 0)
        .as("identifiant semé par Symfony, entier borné : %s", node)
        .isTrue();
    return node.asInt();
  }

  private void takeSnapshot() {
    snapshot.clear();
    try (Connection conn = NotifCompatStack.root();
        Statement st = conn.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT id, kind, endpoint, endpoint_hash, p256dh, auth, device, created_at,"
                    + " last_success_at, user_id FROM taskora.push_subscription WHERE "
                    + owned
                    + " ORDER BY id")) {
      while (rs.next()) {
        snapshot.add(
            "("
                + rs.getInt(1)
                + ", "
                + lit(rs.getString(2))
                + ", "
                + lit(rs.getString(3))
                + ", "
                + lit(rs.getString(4))
                + ", "
                + lit(rs.getString(5))
                + ", "
                + lit(rs.getString(6))
                + ", "
                + lit(rs.getString(7))
                + ", "
                + lit(rs.getString(8))
                + ", "
                + lit(rs.getString(9))
                + ", "
                + rs.getInt(10)
                + ")");
      }
    } catch (SQLException e) {
      throw new IllegalStateException(
          "lecture de l'état initial impossible (SQLState " + e.getSQLState() + ")");
    }
    assertThat(snapshot).as("abonnements semés").hasSize(3);
  }

  /** Rétablit à l'identique les abonnements des comptes du corpus. */
  void restore() {
    NotifCompatStack.exec(
        "DELETE FROM taskora.push_subscription WHERE " + owned,
        "INSERT INTO taskora.push_subscription (id, kind, endpoint, endpoint_hash, p256dh, auth,"
            + " device, created_at, last_success_at, user_id) VALUES "
            + String.join(", ", snapshot));
  }

  /**
   * État des abonnements des comptes du corpus, comparable d'un amont à l'autre : une ligne créée
   * par le cas perd son {@code id} et sa date (auto-incrément et horloge), les autres sont
   * complètes.
   */
  List<String> state() {
    List<String> seeded = List.of(values.get("aliceDevice"), values.get("bobDevice"));
    List<String> out = new ArrayList<>();
    try (Connection conn = NotifCompatStack.root();
        Statement st = conn.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT id, kind, endpoint, endpoint_hash, p256dh, auth, device, created_at,"
                    + " last_success_at, user_id FROM taskora.push_subscription WHERE "
                    + owned
                    + " ORDER BY endpoint_hash")) {
      while (rs.next()) {
        String id = rs.getString(1);
        boolean known =
            seeded.contains(id) || snapshot.stream().anyMatch(v -> v.startsWith("(" + id + ", "));
        out.add(
            String.join(
                "|",
                known ? id : "nouvel-id",
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                rs.getString(6),
                String.valueOf(rs.getString(7)),
                known ? rs.getString(8) : "nouvelle-date",
                String.valueOf(rs.getString(9)),
                rs.getString(10)));
      }
    } catch (SQLException e) {
      throw new IllegalStateException(
          "lecture de l'état impossible (SQLState " + e.getSQLState() + ")");
    }
    return out;
  }

  // ---------------------------------------------------------------- jeu d'un cas

  String resolve(String text) {
    Matcher m = PLACEHOLDER.matcher(text);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      String value = values.get(m.group(1));
      assertThat(value).as("repère %s", m.group(1)).isNotNull();
      m.appendReplacement(out, Matcher.quoteReplacement(value));
    }
    m.appendTail(out);
    return out.toString();
  }

  private Response request(String base, Case k) {
    RequestSpecification s = as(base, null).header("Host", HOST);
    switch (k.as()) {
      case "alice" -> s = s.header("Authorization", "Bearer " + alice.token());
      case "bob" -> s = s.header("Authorization", "Bearer " + bob.token());
      case "dan" -> s = s.header("Authorization", "Bearer " + dan.token());
      case "bad" -> s = s.header("Authorization", "Bearer abc.def.ghi");
      case "basic" -> s = s.header("Authorization", "Basic YWxpY2U6eA==");
      case "empty" -> s = s.header("Authorization", "Bearer ");
      default -> {
        // aucun jeton
      }
    }
    if (k.body() != null) {
      // {p256dh} et {auth} d'abord : le corps contient aussi des accolades JSON.
      s =
          s.contentType("application/json")
              .body(resolve(k.body()).getBytes(StandardCharsets.UTF_8));
    }
    return s.request(k.method(), resolve(k.path()));
  }

  /** Issue d'un cas : les deux réponses et l'état de la table après chacune. */
  record Played(
      Response symfony, List<String> symfonyState, Response service, List<String> serviceState) {}

  Played play(Case k) {
    if (k.testsAnExistingSubscriptionOfItsAccount()) {
      // Garde : aucun appel sortant de Symfony. Ne part que si Symfony n'a pas de clés VAPID.
      Response config = as(SYMFONY, bob).header("Host", HOST).get(P);
      assertThat(NotifCompatStack.json(config).get("configured").asBoolean())
          .as("VAPID est configuré dans la pile : ce cas ne doit pas être joué (-Dcompat.vapid=on)")
          .isFalse();
    }
    restore();
    Response sf = request(SYMFONY, k);
    List<String> sfState = state();
    restore();
    Response at = request(NOTIFICATION, k);
    List<String> atState = state();
    return new Played(sf, sfState, at, atState);
  }

  // ---------------------------------------------------------------- comparaison

  private static Map<String, String> compared(Response r) {
    Map<String, String> h = new LinkedHashMap<>();
    r.getHeaders().forEach(x -> h.put(x.getName().toLowerCase(Locale.ROOT), x.getValue()));
    Map<String, String> out = new LinkedHashMap<>();
    String type = h.get("content-type");
    out.put("content-type", type == null ? null : HeaderNormalizer.compactSemicolons(type));
    out.put("cache-control", h.get("cache-control"));
    out.put("www-authenticate", h.get("www-authenticate"));
    out.put("allow présent", String.valueOf(h.containsKey("allow")));
    return out;
  }

  private static String raw(Response r) {
    String s = r.asString();
    return s == null ? "" : s;
  }

  private static JsonNode treeOf(Response r) {
    try {
      return raw(r).isEmpty() ? null : NotifCompatStack.JSON.readTree(raw(r));
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static boolean sameBody(Response sf, Response at) {
    JsonNode a = treeOf(sf);
    JsonNode b = treeOf(at);
    if (a == null || b == null) {
      return raw(sf).equals(raw(at));
    }
    if (sf.statusCode() == 201 && a instanceof ObjectNode x && b instanceof ObjectNode y) {
      // L'id d'une ligne neuve dépend de l'auto-incrément ; l'état de la table est comparé à part.
      if (x.path("id").asInt(0) < 1 || y.path("id").asInt(0) < 1) {
        return false;
      }
      x.put("id", 0);
      y.put("id", 0);
    }
    return a.equals(b);
  }

  /** Statut, en-têtes, arbre JSON et état de la table identiques (cas comparés). */
  static void assertSame(Case k, Played p) {
    assertThat(p.service().statusCode())
        .as("%s : statut", k.label())
        .isEqualTo(p.symfony().statusCode());
    assertThat(compared(p.service()))
        .as("%s : en-têtes", k.label())
        .isEqualTo(compared(p.symfony()));
    assertThat(sameBody(p.symfony(), p.service()))
        .as("%s : corps Symfony %s / service %s", k.label(), raw(p.symfony()), raw(p.service()))
        .isTrue();
    assertThat(p.serviceState()).as("%s : état de la table", k.label()).isEqualTo(p.symfonyState());
  }

  private static void assertResponses(Case k, Played p) {
    Expect service = k.rule().service();
    assertThat(p.service().statusCode())
        .as("%s : statut du service (%s)", k.label(), raw(p.service()))
        .isEqualTo(service.status());
    assertThat(service.check().test(raw(p.service()), treeOf(p.service())))
        .as(
            "%s : le service doit donner « %s » ; reçu %s",
            k.label(), service.what(), raw(p.service()))
        .isTrue();
    List<String> accepted = new ArrayList<>();
    boolean symfonyOk = false;
    for (Expect e : k.rule().symfony()) {
      accepted.add(e.what());
      symfonyOk |=
          p.symfony().statusCode() == e.status()
              && e.check().test(raw(p.symfony()), treeOf(p.symfony()));
    }
    assertThat(symfonyOk)
        .as(
            "%s (%s) : Symfony doit donner %s ; reçu %d",
            k.label(), k.divergence(), accepted, p.symfony().statusCode())
        .isTrue();
  }

  /** Cas rattaché à une divergence : réponses et, selon le cas, état de la table. */
  void assertDivergence(Case k) throws InterruptedException, ExecutionException {
    switch (k.divergence()) {
      case "EN7" -> assertParallel(k);
      case "N-DV-8" -> assertTies(k, play(k));
      case "N-DV-6" -> {
        Played p = play(k);
        assertResponses(k, p);
        String stored = k.label().contains("true") ? "1" : "12";
        String fresh = "t2-compat-" + RUN + "-neuf";
        assertThat(deviceColumn(p.symfonyState(), fresh))
            .as("%s : libellé stocké par Symfony", k.label())
            .isEqualTo(stored);
        assertThat(deviceColumn(p.serviceState(), fresh))
            .as("%s : libellé stocké par notification-service", k.label())
            .isEqualTo("null");
      }
      default -> {
        restore();
        List<String> before = state();
        Played p = play(k);
        assertResponses(k, p);
        assertThat(p.serviceState())
            .as("%s : notification-service n'a rien écrit ni supprimé", k.label())
            .isEqualTo(before);
      }
    }
  }

  private static String deviceColumn(List<String> state, String endpointMark) {
    List<String> rows = state.stream().filter(r -> r.contains(endpointMark + "|")).toList();
    assertThat(rows).as("une ligne pour l'endpoint neuf").hasSize(1);
    return rows.getFirst().split("\\|", -1)[6];
  }

  private void assertParallel(Case k) throws InterruptedException, ExecutionException {
    restore();
    for (Response r : twice(SYMFONY, k)) {
      assertThat(k.rule().symfony().stream().anyMatch(e -> e.status() == r.statusCode()))
          .as("%s : Symfony donne 201 ou 500, reçu %d", k.label(), r.statusCode())
          .isTrue();
    }
    restore();
    List<Response> responses = twice(NOTIFICATION, k);
    assertThat(responses).extracting(Response::statusCode).containsOnly(201);
    assertThat(responses.stream().map(r -> treeOf(r).get("id").asInt()).distinct().toList())
        .as("%s : même id pour les deux", k.label())
        .hasSize(1);
    assertThat(state().stream().filter(r -> r.contains("-parallele|")).count())
        .as("%s : une seule ligne", k.label())
        .isEqualTo(1);
  }

  private List<Response> twice(String base, Case k)
      throws InterruptedException, ExecutionException {
    Callable<Response> call = () -> request(base, k);
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      List<Response> out = new ArrayList<>();
      for (Future<Response> f : pool.invokeAll(List.of(call, call))) {
        out.add(f.get());
      }
      return out;
    }
  }

  private static void assertTies(Case k, Played p) {
    assertThat(p.symfony().statusCode()).as("%s : Symfony", k.label()).isEqualTo(200);
    assertThat(p.service().statusCode()).as("%s : notification-service", k.label()).isEqualTo(200);
    assertThat(compared(p.service()))
        .as("%s : en-têtes", k.label())
        .isEqualTo(compared(p.symfony()));
    JsonNode a = treeOf(p.symfony());
    JsonNode b = treeOf(p.service());
    assertThat(b.get("configured")).isEqualTo(a.get("configured"));
    assertThat(b.get("publicKey")).isEqualTo(a.get("publicKey"));
    Set<JsonNode> expected = new HashSet<>();
    a.get("devices").forEach(expected::add);
    Set<JsonNode> actual = new HashSet<>();
    b.get("devices").forEach(actual::add);
    assertThat(actual).as("%s : mêmes appareils", k.label()).isEqualTo(expected);
    JsonNode devices = b.get("devices");
    assertThat(devices.size()).isEqualTo(2);
    assertThat(devices.get(0).get("createdAt")).isEqualTo(devices.get(1).get("createdAt"));
    assertThat(devices.get(0).get("id").asInt())
        .as("%s : ordre id DESC à la seconde", k.label())
        .isGreaterThan(devices.get(1).get("id").asInt());
  }
}

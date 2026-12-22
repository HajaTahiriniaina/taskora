package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Corpus de miroir de T3 (contrat notification-service.internal.yaml) : {@code POST
 * /internal/notifications} joué sur Symfony puis sur notification-service, même base de la pile
 * jetable, même corps à l'{@code eventId} près (le reçu est commun). Aucun abonnement push n'est
 * créé : aucun envoi. Le secret est lu dans {@code INTERNAL_SECRET_BOARD_TO_NOTIFICATION}, jamais
 * écrit ni journalisé.
 */
final class T3MirrorSeed {
  static final java.util.Set<String> INTENTIONAL_DIVERGENCES = java.util.Set.of("EN9");
  static final String PATH = "/internal/notifications";
  static final String SECRET_HEADER = "X-Internal-Secret";

  /** Fuseau des colonnes DATETIME, écrites à l'heure de Paris par les deux amonts. */
  private static final ZoneId DB_ZONE = ZoneId.of("Europe/Paris");

  /** Messages semés : le contrôle de fuite de la CI cherche ce préfixe. */
  static final String MESSAGE = "t3-compat-miroir /é";

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9]+)}");

  static String secret() {
    String secret = System.getenv("INTERNAL_SECRET_BOARD_TO_NOTIFICATION");
    assertThat(secret != null && !secret.isBlank())
        .as("variable INTERNAL_SECRET_BOARD_TO_NOTIFICATION absente de l'environnement du job")
        .isTrue();
    return secret;
  }

  /** POST brut ; {@code auth} : good, none, empty, wrong ou jwt (jeton seul). */
  static Response post(String base, String auth, byte[] body, Account account) {
    RequestSpecification spec = as(base, null).contentType("application/json");
    switch (auth) {
      case "good" -> spec = spec.header(SECRET_HEADER, secret());
      case "empty" -> spec = spec.header(SECRET_HEADER, "");
      case "wrong" -> spec = spec.header(SECRET_HEADER, "secret-factice-" + "x".repeat(32));
      case "jwt" -> spec = spec.header("Authorization", "Bearer " + account.token());
      default -> {
        // aucun en-tête
      }
    }
    if (body.length > 0) {
      spec = spec.body(body);
    }
    return spec.post(PATH);
  }

  /**
   * Cas du corpus.
   *
   * @param status statut attendu de notification-service (et de Symfony si le cas est comparé)
   * @param expected {@code created} attendu pour un 200, message d'erreur sinon
   * @param divergence divergence nommée, ou nul si le cas est comparé
   */
  record Case(
      String label, String auth, String body, int status, String expected, String divergence) {
    boolean compared() {
      return divergence == null;
    }

    int created() {
      return status == 200 ? Integer.parseInt(expected) : 0;
    }
  }

  // ---------------------------------------------------------------- corpus symbolique

  private static Map<String, String> fields() {
    Map<String, String> f = new LinkedHashMap<>();
    f.put("eventId", "\"{eventId}\"");
    f.put("type", "\"card_comment\"");
    f.put("actorId", "{alice}");
    f.put("recipientIds", "[{bob}]");
    f.put("message", "\"" + MESSAGE + "\"");
    f.put("boardId", "{board}");
    f.put("cardId", "{card}");
    return f;
  }

  private static String json(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(e -> "\"" + e.getKey() + "\":" + e.getValue())
        .collect(Collectors.joining(",", "{", "}"));
  }

  /** Corps par défaut, champs remplacés par paires (nom, JSON brut) ; nul : champ retiré. */
  private static String with(String... pairs) {
    Map<String, String> f = fields();
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i + 1] == null) {
        f.remove(pairs[i]);
      } else {
        f.put(pairs[i], pairs[i + 1]);
      }
    }
    return json(f);
  }

  private static Case ok(String label, int created, String body) {
    return new Case(label, "good", body, 200, String.valueOf(created), null);
  }

  private static Case bad(String label, String message, String body) {
    return new Case(label, "good", body, 400, message, null);
  }

  private static Case json400(String label, String body) {
    return bad(label, "JSON invalide.", body);
  }

  private static Case missing(String field, String body) {
    return bad("champ absent ou vide : " + field + " " + shorten(body), required(field), body);
  }

  private static Case invalid(String field, String value) {
    return bad(field + " invalide : " + shorten(value), wrong(field), with(field, value));
  }

  private static String shorten(String value) {
    return value.length() <= 40 ? value : value.substring(0, 20) + "… (" + value.length() + ")";
  }

  private static String required(String field) {
    return "Le champ \"" + field + "\" est obligatoire.";
  }

  private static String wrong(String field) {
    return "Le champ \"" + field + "\" est invalide.";
  }

  private static Case denied(String label, String auth, String body) {
    return new Case(label, auth, body, 401, "Accès interne refusé.", null);
  }

  static List<Case> corpus() {
    List<Case> k = new ArrayList<>();
    // créations
    k.add(ok("nominal", 1, with()));
    k.add(
        ok(
            "acteur exclu, doublons, inconnu ignoré",
            2,
            with("recipientIds", "[{carla},{bob},{alice},{carla},999999999]")));
    k.add(ok("eventId en majuscules", 1, with("eventId", "\"{EVENTID}\"")));
    k.add(ok("actorId nul", 2, with("actorId", "null", "recipientIds", "[{alice},{bob}]")));
    k.add(ok("actorId inconnu", 1, with("actorId", "999999999")));
    k.add(ok("actorId hors INT", 1, with("actorId", "3000000000")));
    k.add(ok("acteur seul destinataire", 0, with("recipientIds", "[{alice},{alice}]")));
    k.add(ok("destinataires tous inconnus", 0, with("recipientIds", "[999999999]")));
    k.add(ok("destinataire hors INT ignoré", 1, with("recipientIds", "[3000000000,{bob}]")));
    k.add(ok("tableau sans carte", 1, with("cardId", null)));
    k.add(ok("ni tableau ni carte", 1, with("boardId", null, "cardId", null)));
    k.add(ok("tableau et carte nuls", 1, with("boardId", "null", "cardId", "null")));
    k.add(ok("carte sans tableau", 1, with("boardId", null)));
    k.add(ok("tableau disparu", 0, with("boardId", "999999999")));
    k.add(ok("carte disparue", 0, with("cardId", "999999999")));
    k.add(ok("boardId hors INT", 0, with("boardId", "2147483648")));
    k.add(ok("cardId Long.MAX", 0, with("cardId", "9223372036854775807")));
    for (String type :
        List.of(
            "board_invite",
            "member_joined",
            "member_removed",
            "card_assigned",
            "card_moved",
            "card_due")) {
      k.add(ok("type " + type, 1, with("type", "\"" + type + "\"")));
    }
    k.add(ok("message de 500 points de code", 1, with("message", "\"" + "😀".repeat(500) + "\"")));
    k.add(
        ok(
            "message à échappements",
            1,
            with("message", "\"t3-compat- \\\"a\\\" \\\\ \\n </b> \\u2028\"")));
    k.add(ok("champ inconnu ignoré", 1, with("autre", "{\"x\":[1]}")));
    k.add(ok("clé répétée : la dernière gagne", 1, "{\"type\":\"zz\"," + with().substring(1)));
    k.add(
        ok(
            "500 destinataires",
            500,
            with("recipientIds", "[{many}]", "boardId", null, "cardId", null)));
    // corps
    k.add(json400("corps vide", ""));
    k.add(json400("corps tableau", "[]"));
    k.add(json400("corps null", "null"));
    k.add(json400("corps chaîne", "\"x\""));
    k.add(json400("JSON tronqué", "{\"eventId\":"));
    k.add(json400("suite après l'objet", with() + " x"));
    k.add(json400("BOM", "\ufeff" + with()));
    k.add(json400("UTF-8 invalide", with("message", "\"a{xff}b\"")));
    k.add(json400("surrogat isolé", with("message", "\"a\\ud800b\"")));
    // présence
    k.add(missing("eventId", "{}"));
    for (String field : List.of("eventId", "type", "actorId", "recipientIds", "message")) {
      k.add(missing(field, with(field, null)));
    }
    k.add(missing("message", with("message", "\"\"")));
    k.add(missing("message", with("message", "null")));
    k.add(missing("actorId", with("actorId", "\"\"")));
    k.add(
        bad(
            "présences contrôlées avant les validités",
            required("message"),
            with("eventId", "\"zz\"", "message", null)));
    // validité
    k.add(invalid("eventId", "\"pas-un-uuid\""));
    k.add(invalid("eventId", "12"));
    k.add(invalid("type", "\"autre\""));
    k.add(invalid("actorId", "0"));
    k.add(invalid("actorId", "\"1\""));
    k.add(invalid("actorId", "1.0"));
    k.add(invalid("recipientIds", "[]"));
    k.add(invalid("recipientIds", "{\"0\":1}"));
    k.add(invalid("recipientIds", "[0]"));
    k.add(invalid("recipientIds", "[\"1\"]"));
    k.add(
        invalid(
            "recipientIds",
            IntStream.rangeClosed(1, 501)
                .mapToObj(Integer::toString)
                .collect(Collectors.joining(",", "[", "]"))));
    k.add(invalid("message", "12"));
    k.add(invalid("message", "\"" + "é".repeat(501) + "\""));
    k.add(invalid("boardId", "0"));
    k.add(invalid("boardId", "\"x\""));
    k.add(invalid("cardId", "-1"));
    k.add(invalid("cardId", "true"));
    k.add(invalid("cardId", "99999999999999999999"));
    // secret
    k.add(denied("401 sans secret", "none", with()));
    k.add(denied("401 secret vide", "empty", with()));
    k.add(denied("401 secret faux", "wrong", with()));
    k.add(denied("401 JWT seul", "jwt", with()));
    k.add(denied("401 avant le corps", "wrong", "[]"));
    // divergence
    k.add(
        new Case(
            "EN9 eventId suivi d'un saut de ligne",
            "good",
            with("eventId", "\"{eventId}\\n\""),
            400,
            wrong("eventId"),
            "EN9"));
    return List.copyOf(k);
  }

  // ---------------------------------------------------------------- semis sur la pile

  Account alice;
  Account bob;
  Account carla;
  private final Map<String, String> values = new LinkedHashMap<>();

  static T3MirrorSeed seed() {
    T3MirrorSeed s = new T3MirrorSeed();
    s.alice = NotifCompatStack.register("Alice Miroir T3");
    s.bob = NotifCompatStack.register("Bob Miroir T3");
    s.carla = NotifCompatStack.register("Carla Miroir T3");
    int[] ids = NotifCompatStack.boardWithCard(s.alice, "Miroir T3 /é");
    s.values.put("alice", String.valueOf(s.alice.id()));
    s.values.put("bob", String.valueOf(s.bob.id()));
    s.values.put("carla", String.valueOf(s.carla.id()));
    s.values.put("board", String.valueOf(ids[0]));
    s.values.put("card", String.valueOf(ids[2]));
    s.values.put("many", s.manyRecipients());
    return s;
  }

  /** 500 comptes synthétiques sans mot de passe utilisable, insérés par JDBC. */
  private String manyRecipients() {
    String run = UUID.randomUUID().toString().replace("-", "");
    String rows =
        IntStream.range(0, 500)
            .mapToObj(i ->
                "('notif-compat-"
                    + run
                    + "-"
                    + i
                    + "@exemple.test', 'U', 'hash-factice', '#6366f1', '[]', NOW())")
            .collect(Collectors.joining(","));
    NotifCompatStack.exec(
        "INSERT INTO taskora.`user` (email, name, password, avatar_color, roles, created_at) VALUES "
            + rows);
    List<String> ids =
        column("SELECT id FROM taskora.`user` WHERE email LIKE 'notif-compat-" + run + "-%'");
    assertThat(ids).hasSize(500);
    return String.join(",", ids);
  }

  private static List<String> column(String sql) {
    return rows(sql).stream().map(List::getFirst).toList();
  }

  private static List<List<String>> rows(String sql) {
    try (Connection c = NotifCompatStack.root();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      List<List<String>> out = new ArrayList<>();
      int n = rs.getMetaData().getColumnCount();
      while (rs.next()) {
        List<String> row = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
          row.add(String.valueOf(rs.getString(i)));
        }
        out.add(row);
      }
      return out;
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec (SQLState " + e.getSQLState() + ")");
    }
  }

  // ---------------------------------------------------------------- jeu d'un cas

  private byte[] body(String template, String eventId) {
    Matcher m = PLACEHOLDER.matcher(template);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      String name = m.group(1);
      String value =
          switch (name) {
            case "eventId" -> eventId;
            case "EVENTID" -> eventId.toUpperCase(java.util.Locale.ROOT);
            case "xff" -> "\u0000XFF\u0000";
            default -> values.get(name);
          };
      assertThat(value).as("repère %s", name).isNotNull();
      m.appendReplacement(out, Matcher.quoteReplacement(value));
    }
    m.appendTail(out);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    String[] parts = out.toString().split("\u0000XFF\u0000", -1);
    for (int i = 0; i < parts.length; i++) {
      if (i > 0) {
        bytes.write(0xFF);
      }
      bytes.writeBytes(parts[i].getBytes(StandardCharsets.UTF_8));
    }
    return bytes.toByteArray();
  }

  /**
   * Effet d'un appel : lignes ajoutées, sans identifiants ni horodatages (comparés à part), et
   * charges mises en file.
   */
  record Effect(
      Response response,
      List<List<String>> notifications,
      List<LocalDateTime> createdAt,
      List<List<String>> receipts,
      List<String> payloads) {}

  Effect play(String base, Case k) {
    String eventId = UUID.randomUUID().toString();
    long last = NotifCompatStack.count("SELECT COALESCE(MAX(id), 0) FROM taskora.notification");
    long lastDelivery =
        NotifCompatStack.count("SELECT COALESCE(MAX(id), 0) FROM notification.push_delivery");
    Response r = post(base, k.auth(), body(k.body(), eventId), alice);
    List<List<String>> added =
        rows(
            "SELECT recipient_id, actor_id, type, message, board_id, card_id, is_read, created_at"
                + " FROM taskora.notification WHERE id > "
                + last
                + " ORDER BY id");
    return new Effect(
        r,
        added.stream().map(row -> row.subList(0, 7)).toList(),
        added.stream().map(row -> LocalDateTime.parse(row.get(7).replace(' ', 'T'))).toList(),
        rows(
            "SELECT type FROM taskora.internal_event_receipt WHERE event_id = "
                + NotifCompatStack.lit(eventId)),
        column(
            "SELECT CAST(payload AS CHAR) FROM notification.push_delivery WHERE id > "
                + lastDelivery
                + " ORDER BY id"));
  }

  /** Vrai si l'amont annonce Web Push configuré. */
  boolean pushConfigured(String base) {
    Response r = as(base, alice).header("Host", NotifCompatStack.HOST).get("/api/push");
    assertThat(r.statusCode()).isEqualTo(200);
    return NotifCompatStack.json(r).get("configured").asBoolean();
  }

  static boolean closeInTime(List<LocalDateTime> a, List<LocalDateTime> b) {
    for (int i = 0; i < a.size(); i++) {
      Duration gap = Duration.between(a.get(i).atZone(DB_ZONE), b.get(i).atZone(DB_ZONE));
      if (gap.abs().compareTo(Duration.ofMinutes(2)) > 0) {
        return false;
      }
    }
    return true;
  }

  /** Charge attendue de {@code Notifier} pour les lignes écrites (Web Push configuré seulement). */
  Map<String, String> expectedPayload(List<String> notification) {
    String type = notification.get(2);
    String message = notification.get(3);
    String board = notification.get(4);
    String card = notification.get(5);
    boolean hasBoard = !"null".equals(board);
    boolean hasCard = !"null".equals(card);
    Map<String, String> p = new LinkedHashMap<>();
    p.put(
        "title",
        hasBoard
            ? column("SELECT title FROM taskora.board WHERE id = " + board).getFirst()
            : "Taskora");
    p.put("body", message);
    p.put(
        "url",
        hasCard && hasBoard
            ? "/boards/" + board + "?card=" + card
            : hasBoard ? "/boards/" + board : "/boards");
    p.put("tag", hasCard ? "card-" + card : type);
    p.put("type", type);
    return p;
  }
}

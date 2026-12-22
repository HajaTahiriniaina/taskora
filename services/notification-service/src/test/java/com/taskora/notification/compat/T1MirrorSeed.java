package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.HOST;
import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static com.taskora.notification.compat.NotifCompatStack.lit;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import com.taskora.notification.support.ContractSchema;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Corpus de miroir de T1 (N-ADR-11 point 5, ordre de travail §3.2) : comptes, tableaux, cartes et
 * membres semés <b>par l'API Symfony</b> (dont un vrai {@code board_invite} par l'ajout d'un
 * membre), puis notifications synthétiques par JDBC root de la pile jetable : 45 pour Bob dont 5
 * non lues, ex aequo à la seconde, chacun des 7 types, sans tableau, sans acteur, tableau et carte
 * dans la corbeille, heure ambiguë d'octobre, heure d'été et heure inexistante de mars.
 *
 * <p>Chaque requête est jouée sur une copie <b>identique</b> des données : l'état des notifications
 * est rétabli (mêmes identifiants) avant chaque côté, puis Symfony ({@code api:80}) et
 * notification-service ({@code notification:8080}) reçoivent la même requête, le même en-tête
 * {@code Host}, les mêmes jetons.
 *
 * <p>Chaque cas est soit <b>comparé</b>, soit rattaché à une divergence nommée de {@link
 * #INTENTIONAL_DIVERGENCES} : Symfony doit alors donner la réponse de {@code main} décrite par la
 * divergence OU la réponse corrigée (PR #54, non fusionnée), et notification-service la valeur du
 * contrat. Le corpus de {@link #corpus()} est symbolique ({@code {bobCard}}…) : il se vérifie sans
 * pile ({@code MirrorScopeTest}).
 */
final class T1MirrorSeed {
  static final Set<String> INTENTIONAL_DIVERGENCES =
      Set.of("EN1", "EN2", "EN3", "EN4", "N-DV-8", "N-DV-10");

  /** En-têtes hors comparaison (contrat, {@code x-tranches.T1.mirror}). */
  static final Set<String> EXCLUDED =
      Set.of(
          "date",
          "server",
          "x-powered-by",
          "x-taskora-backend",
          "vary",
          "content-length",
          "x-robots-tag",
          "connection",
          "keep-alive",
          "transfer-encoding",
          "content-encoding");

  private static final String STAMP = "2026-12-01 10:00:00";
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)}");
  private static final Pattern ID_IN_PATH = Pattern.compile("/api/notifications/(\\d+)");

  // ---------------------------------------------------------------- attendus des divergences

  /**
   * Contrôle d'une réponse : corps brut, arbre JSON (nul si absent ou invalide), identifiant visé.
   */
  interface Check {
    boolean test(String raw, JsonNode json, int id);
  }

  /** Réponse attendue. */
  record Expect(int status, String what, Check check) {}

  /**
   * Réponses admises de Symfony (main ou corrigé) et réponse du contrat pour notification-service.
   */
  record Rule(String reference, List<Expect> symfony, Expect service) {}

  static Expect error(int status, String message) {
    return new Expect(
        status,
        status + " " + message,
        (raw, json, id) ->
            json != null && json.size() == 1 && message.equals(json.path("error").asString()));
  }

  static final Expect OK_READ =
      new Expect(
          200,
          "200 notification lue",
          (raw, json, id) ->
              json != null
                  && json.path("read").asBoolean(false)
                  && json.path("id").asInt() == id
                  && ContractSchema.violations("Notification", json).isEmpty());
  static final Expect NO_CONTENT =
      new Expect(204, "204 sans corps", (raw, json, id) -> raw.isEmpty());
  static final Expect NOT_FOUND = error(404, "Ressource introuvable.");
  static final Expect SF_500 = error(500, "Erreur interne du serveur.");
  static final Expect SF_ERREUR = error(404, "Erreur");
  static final Expect SF_TRASH = error(404, "Cet élément est dans la corbeille.");
  static final Expect SF_ROUTE_PARAMETER =
      error(404, "The value for the \"id\" route parameter is invalid.");
  static final Expect SF_NO_ROUTE =
      new Expect(
          404,
          "404 No route found for …",
          (raw, json, id) ->
              json != null && json.path("error").asString().startsWith("No route found for \""));

  static final Rule EN1_READ = new Rule("EN1", List.of(SF_500, OK_READ), OK_READ);
  static final Rule EN1_DELETE = new Rule("EN1", List.of(SF_500, NO_CONTENT), NO_CONTENT);
  static final Rule EN2 = new Rule("EN2", List.of(SF_ERREUR, NOT_FOUND), NOT_FOUND);
  static final Rule EN2_WITHOUT_CARD =
      new Rule("EN2", List.of(SF_500, SF_ERREUR, NOT_FOUND), NOT_FOUND);
  static final Rule EN3_READ = new Rule("EN3", List.of(SF_TRASH, OK_READ), OK_READ);
  static final Rule EN3_DELETE = new Rule("EN3", List.of(SF_TRASH, NO_CONTENT), NO_CONTENT);
  static final Rule EN4_ROUTE = new Rule("EN4", List.of(SF_ROUTE_PARAMETER, NOT_FOUND), NOT_FOUND);
  static final Rule EN4_PADDED_READ = new Rule("EN4", List.of(OK_READ), NOT_FOUND);
  static final Rule EN4_PADDED_DELETE = new Rule("EN4", List.of(NO_CONTENT), NOT_FOUND);
  static final Rule NDV10_ID =
      new Rule("N-DV-10", List.of(SF_ROUTE_PARAMETER, NOT_FOUND), NOT_FOUND);
  static final Rule NDV10_PATH = new Rule("N-DV-10", List.of(SF_NO_ROUTE), NOT_FOUND);

  // ---------------------------------------------------------------- corpus symbolique

  /**
   * Cas du corpus.
   *
   * @param label libellé
   * @param method méthode
   * @param path chemin avec des repères {@code {bobCard}}…
   * @param as {@code bob}, {@code carla}, {@code dan}, {@code none}, {@code bad}, {@code basic},
   *     {@code empty}
   * @param body corps JSON, ou nul
   * @param divergence divergence nommée, ou nul si comparé
   * @param rule attendus de la divergence ({@code N-DV-8} : comparaison des ex aequo)
   */
  record Case(
      String label,
      String method,
      String path,
      String as,
      String body,
      String divergence,
      Rule rule) {
    boolean compared() {
      return divergence == null;
    }

    boolean mutates() {
      return "POST".equals(method) || "DELETE".equals(method);
    }
  }

  private static Case c(String label, String method, String path, String as) {
    return new Case(label, method, path, as, null, null, null);
  }

  private static Case withBody(String label, String method, String path, String as, String body) {
    return new Case(label, method, path, as, body, null, null);
  }

  private static Case d(String label, String method, String path, String as, Rule rule) {
    return new Case(label, method, path, as, null, rule.reference(), rule);
  }

  /** Corpus complet, sans pile : les identifiants sont résolus par {@link #resolve}. */
  static List<Case> corpus() {
    List<Case> k = new ArrayList<>();
    String list = "/api/notifications";
    String count = "/api/notifications/unread-count";
    String all = "/api/notifications/read-all";
    // lectures
    k.add(new Case("GET liste Bob", "GET", list, "bob", null, "N-DV-8", null));
    k.add(c("GET liste Carla", "GET", list, "carla"));
    k.add(c("GET liste sans notification", "GET", list, "dan"));
    k.add(c("GET unread-count Bob", "GET", count, "bob"));
    k.add(c("GET unread-count Carla", "GET", count, "carla"));
    k.add(c("GET unread-count sans notification", "GET", count, "dan"));
    k.add(c("HEAD liste Bob", "HEAD", list, "bob"));
    k.add(c("HEAD unread-count Bob", "HEAD", count, "bob"));
    k.add(c("GET liste avec barre finale", "GET", list + "/", "bob"));
    // authentification
    k.add(c("401 GET liste sans jeton", "GET", list, "none"));
    k.add(c("401 GET unread-count sans jeton", "GET", count, "none"));
    k.add(c("401 POST read-all sans jeton", "POST", all, "none"));
    k.add(c("401 POST read sans jeton", "POST", "/api/notifications/{bobCard}/read", "none"));
    k.add(c("401 DELETE sans jeton", "DELETE", "/api/notifications/{bobCard}", "none"));
    k.add(c("401 GET liste jeton invalide", "GET", list, "bad"));
    k.add(c("401 GET liste Basic", "GET", list, "basic"));
    k.add(c("401 GET liste Bearer vide", "GET", list, "empty"));
    k.add(c("401 POST read jeton invalide", "POST", "/api/notifications/{bobCard}/read", "bad"));
    k.add(
        c(
            "401 avant l'id : POST read abc sans jeton",
            "POST",
            "/api/notifications/abc/read",
            "none"));
    k.add(
        c(
            "401 avant l'id : DELETE 99999999999 sans jeton",
            "DELETE",
            "/api/notifications/99999999999",
            "none"));
    // marquage et suppression comparés
    k.add(c("POST read Bob avec carte", "POST", "/api/notifications/{bobCard}/read", "bob"));
    k.add(c("DELETE Bob avec carte", "DELETE", "/api/notifications/{bobCard}", "bob"));
    k.add(c("POST read inexistante", "POST", "/api/notifications/{missing}/read", "bob"));
    k.add(c("DELETE inexistante", "DELETE", "/api/notifications/{missing}", "bob"));
    k.add(c("POST read id 0", "POST", "/api/notifications/0/read", "bob"));
    k.add(c("DELETE id 0", "DELETE", "/api/notifications/0", "bob"));
    k.add(c("POST read id -1", "POST", "/api/notifications/-1/read", "bob"));
    k.add(c("POST read-all Bob", "POST", all, "bob"));
    k.add(c("POST read-all Carla", "POST", all, "carla"));
    k.add(c("POST read-all sans notification", "POST", all, "dan"));
    k.add(withBody("POST read-all corps JSON invalide", "POST", all, "bob", "{pas du json"));
    k.add(withBody("POST read-all corps tableau", "POST", all, "bob", "[1,2]"));
    k.add(
        withBody(
            "POST read corps JSON invalide",
            "POST",
            "/api/notifications/{bobCard}/read",
            "bob",
            "{pas du json"));
    // EN1 : notification sans carte
    k.add(
        d(
            "EN1 POST read board_invite sans carte",
            "POST",
            "/api/notifications/{bobInvite}/read",
            "bob",
            EN1_READ));
    k.add(
        d(
            "EN1 POST read member_joined sans carte",
            "POST",
            "/api/notifications/{bobJoined}/read",
            "bob",
            EN1_READ));
    k.add(
        d(
            "EN1 POST read member_removed sans tableau",
            "POST",
            "/api/notifications/{bobRemoved}/read",
            "bob",
            EN1_READ));
    k.add(
        d(
            "EN1 DELETE member_removed sans tableau",
            "DELETE",
            "/api/notifications/{bobRemoved}",
            "bob",
            EN1_DELETE));
    k.add(
        d(
            "EN1 DELETE board_invite sans carte",
            "DELETE",
            "/api/notifications/{bobInvite}",
            "bob",
            EN1_DELETE));
    // EN2 : celle d'un autre
    k.add(
        d(
            "EN2 POST read de Carla avec carte",
            "POST",
            "/api/notifications/{carlaCard}/read",
            "bob",
            EN2));
    k.add(
        d(
            "EN2 DELETE de Carla avec carte",
            "DELETE",
            "/api/notifications/{carlaCard}",
            "bob",
            EN2));
    k.add(
        d(
            "EN2 POST read de Carla sans carte",
            "POST",
            "/api/notifications/{carlaNoCard}/read",
            "bob",
            EN2_WITHOUT_CARD));
    k.add(
        d(
            "EN2 DELETE de Carla sans carte",
            "DELETE",
            "/api/notifications/{carlaNoCard}",
            "bob",
            EN2_WITHOUT_CARD));
    // EN3 : corbeille
    k.add(
        d(
            "EN3 POST read carte dans la corbeille",
            "POST",
            "/api/notifications/{bobTrashedCard}/read",
            "bob",
            EN3_READ));
    k.add(
        d(
            "EN3 DELETE carte dans la corbeille",
            "DELETE",
            "/api/notifications/{bobTrashedCard}",
            "bob",
            EN3_DELETE));
    k.add(
        d(
            "EN3 POST read carte d'un tableau dans la corbeille",
            "POST",
            "/api/notifications/{bobTrashedBoardCard}/read",
            "bob",
            EN3_READ));
    k.add(
        d(
            "EN3 DELETE carte d'un tableau dans la corbeille",
            "DELETE",
            "/api/notifications/{bobTrashedBoardCard}",
            "bob",
            EN3_DELETE));
    // EN4 : identifiant non numérique ou non canonique
    k.add(d("EN4 POST read abc", "POST", "/api/notifications/abc/read", "bob", EN4_ROUTE));
    k.add(d("EN4 DELETE abc", "DELETE", "/api/notifications/abc", "bob", EN4_ROUTE));
    k.add(
        d(
            "EN4 POST read id à zéro initial",
            "POST",
            "/api/notifications/{bobCardPadded}/read",
            "bob",
            EN4_PADDED_READ));
    k.add(
        d(
            "EN4 DELETE id à zéro initial",
            "DELETE",
            "/api/notifications/{bobCardPadded}",
            "bob",
            EN4_PADDED_DELETE));
    // N-DV-10 : hors entier 32 bits, chemin inconnu
    k.add(
        d(
            "N-DV-10 POST read 2147483648",
            "POST",
            "/api/notifications/2147483648/read",
            "bob",
            NDV10_ID));
    k.add(
        d(
            "N-DV-10 DELETE 99999999999",
            "DELETE",
            "/api/notifications/99999999999",
            "bob",
            NDV10_ID));
    k.add(d("N-DV-10 GET chemin inconnu a/b", "GET", "/api/notifications/a/b", "bob", NDV10_PATH));
    k.add(
        d("N-DV-10 POST read/x", "POST", "/api/notifications/{bobCard}/read/x", "bob", NDV10_PATH));
    k.add(
        d(
            "N-DV-10 GET unread-count/x",
            "GET",
            "/api/notifications/unread-count/x",
            "bob",
            NDV10_PATH));
    // méthodes
    k.add(c("405 PUT liste", "PUT", list, "bob"));
    k.add(c("405 POST liste", "POST", list, "bob"));
    k.add(c("405 DELETE liste", "DELETE", list, "bob"));
    k.add(c("405 POST unread-count", "POST", count, "bob"));
    k.add(c("405 GET read-all", "GET", all, "bob"));
    k.add(c("405 GET read-all sans jeton", "GET", all, "none"));
    k.add(c("405 HEAD read-all", "HEAD", all, "bob"));
    k.add(c("405 GET id", "GET", "/api/notifications/{bobCard}", "bob"));
    k.add(c("405 PUT id", "PUT", "/api/notifications/{bobCard}", "bob"));
    k.add(c("405 PATCH id", "PATCH", "/api/notifications/{bobCard}", "bob"));
    k.add(c("405 GET id/read", "GET", "/api/notifications/{bobCard}/read", "bob"));
    k.add(c("405 PUT id/read", "PUT", "/api/notifications/{bobCard}/read", "bob"));
    k.add(c("OPTIONS liste", "OPTIONS", list, "bob"));
    k.add(c("OPTIONS unread-count", "OPTIONS", count, "bob"));
    return List.copyOf(k);
  }

  // ---------------------------------------------------------------- semis sur la pile

  /** Ligne de {@code notification} conservée pour être rétablie à l'identique. */
  private record Row(
      int id,
      String type,
      String message,
      int read,
      LocalDateTime createdAt,
      int recipient,
      Integer actor,
      Integer board,
      Integer card) {}

  Account alice;
  Account bob;
  Account carla;
  Account dan;
  final Map<String, Integer> ids = new LinkedHashMap<>();
  private final List<Row> snapshot = new ArrayList<>();
  private final List<Integer> recipients = new ArrayList<>();

  /**
   * Sème la pile jetable (comptes, tableaux, cartes, membres par l'API ; notifications par JDBC).
   */
  static T1MirrorSeed seed() {
    T1MirrorSeed s = new T1MirrorSeed();
    s.alice = NotifCompatStack.register("Alice Miroir T1");
    s.bob = NotifCompatStack.register("Bob Miroir T1");
    s.carla = NotifCompatStack.register("Carla Miroir T1");
    s.dan = NotifCompatStack.register("Dan Miroir T1");
    int[] first = NotifCompatStack.boardWithCard(s.alice, "Miroir Alpha");
    int[] second = NotifCompatStack.boardWithCard(s.alice, "Miroir Corbeille");
    // une seconde carte du premier tableau, mise ensuite dans la corbeille
    int trashedCard =
        NotifCompatStack.json(
                as(SYMFONY, s.alice)
                    .contentType("application/json")
                    .body("{\"title\":\"Carte supprimée\"}")
                    .post("/api/lists/" + first[1] + "/cards"))
            .get("id")
            .asInt();
    Response invite =
        as(SYMFONY, s.alice)
            .contentType("application/json")
            .body("{\"email\":\"" + s.bob.email() + "\"}")
            .post("/api/boards/" + first[0] + "/members");
    assertThat(invite.statusCode()).as("ajout de membre : %s", invite.asString()).isEqualTo(201);
    NotifCompatStack.exec(
        "UPDATE taskora.board SET deleted_at = '" + STAMP + "' WHERE id = " + second[0],
        "UPDATE taskora.card SET deleted_at = '" + STAMP + "' WHERE id = " + trashedCard);
    s.insertNotifications(first[0], first[2], second[0], second[2], trashedCard);
    s.recipients.addAll(List.of(s.alice.id(), s.bob.id(), s.carla.id(), s.dan.id()));
    s.takeSnapshot();
    return s;
  }

  private static String insert(
      int id,
      String type,
      String message,
      boolean read,
      String createdAt,
      int recipient,
      Integer actor,
      Integer board,
      Integer card) {
    return "INSERT INTO taskora.notification (id, type, message, is_read, created_at, recipient_id,"
        + " actor_id, board_id, card_id) VALUES ("
        + id
        + ", "
        + lit(type)
        + ", "
        + lit(message)
        + ", "
        + (read ? 1 : 0)
        + ", '"
        + createdAt
        + "', "
        + recipient
        + ", "
        + actor
        + ", "
        + board
        + ", "
        + card
        + ")";
  }

  private void insertNotifications(
      int board, int card, int trashedBoard, int trashedBoardCard, int trashedCard) {
    int base = 1_000_000_000 + new Random().nextInt(900) * 1_000_000;
    int bobId = bob.id();
    int carlaId = carla.id();
    int actor = alice.id();
    List<String> sql = new ArrayList<>();
    // 32 ordinaires, du 1er janvier à la minute près ; la plus ancienne est non lue
    for (int i = 1; i <= 32; i++) {
      String stamp = String.format("2026-01-01 %02d:%02d:00", 8 + i / 60, i % 60);
      boolean even = i % 2 == 0;
      sql.add(
          insert(
              base + i,
              even ? "card_comment" : "card_moved",
              "Ordinaire " + i + " « é » \"q\" <b>&amp;</b> 🎉",
              i > 1,
              stamp,
              bobId,
              actor,
              board,
              card));
    }
    ids.put("bobCard", base + 20);
    ids.put("bobCardPadded", -(base + 20));
    // 12 particulières
    sql.add(
        insert(
            base + 1001,
            "card_due",
            "Heure ambiguë d'octobre",
            false,
            "2026-10-25 02:30:00",
            bobId,
            actor,
            board,
            card));
    sql.add(
        insert(
            base + 1002,
            "card_moved",
            "Heure d'été",
            true,
            "2026-07-01 12:00:00",
            bobId,
            actor,
            board,
            card));
    sql.add(
        insert(
            base + 1003,
            "card_assigned",
            "Heure inexistante de mars",
            true,
            "2026-03-29 02:30:00",
            bobId,
            actor,
            board,
            card));
    sql.add(
        insert(base + 1006, "card_assigned", "Ex aequo C", true, STAMP, bobId, actor, board, card));
    sql.add(
        insert(base + 1004, "card_comment", "Ex aequo A", false, STAMP, bobId, actor, board, card));
    sql.add(
        insert(base + 1005, "card_comment", "Ex aequo B", true, STAMP, bobId, actor, board, card));
    sql.add(
        insert(
            base + 1007,
            "member_removed",
            "Retiré du tableau",
            true,
            "2026-11-01 09:00:00",
            bobId,
            actor,
            null,
            null));
    sql.add(
        insert(
            base + 1008,
            "card_due",
            "Acteur supprimé",
            true,
            "2026-11-02 09:00:00",
            bobId,
            null,
            board,
            card));
    sql.add(
        insert(
            base + 1009,
            "board_invite",
            "Invitation",
            true,
            "2026-11-03 09:00:00",
            bobId,
            actor,
            board,
            null));
    sql.add(
        insert(
            base + 1010,
            "member_joined",
            "Nouveau membre",
            true,
            "2026-11-04 09:00:00",
            bobId,
            actor,
            board,
            null));
    sql.add(
        insert(
            base + 1011,
            "card_moved",
            "Carte dans la corbeille",
            false,
            "2026-11-05 09:00:00",
            bobId,
            actor,
            board,
            trashedCard));
    sql.add(
        insert(
            base + 1012,
            "card_comment",
            "Tableau dans la corbeille",
            true,
            "2026-11-06 09:00:00",
            bobId,
            actor,
            trashedBoard,
            trashedBoardCard));
    ids.put("bobInvite", base + 1009);
    ids.put("bobJoined", base + 1010);
    ids.put("bobRemoved", base + 1007);
    ids.put("bobTrashedCard", base + 1011);
    ids.put("bobTrashedBoardCard", base + 1012);
    // Carla : 10, jamais visibles de Bob
    for (int i = 1; i <= 10; i++) {
      boolean none = i == 2;
      sql.add(
          insert(
              base + 2000 + i,
              none ? "member_removed" : "card_comment",
              "Carla " + i,
              i % 3 == 0,
              String.format("2026-12-02 09:%02d:00", i),
              carlaId,
              actor,
              none ? null : board,
              none ? null : card));
    }
    ids.put("carlaCard", base + 2001);
    ids.put("carlaNoCard", base + 2002);
    ids.put("missing", 2_000_000_000);
    NotifCompatStack.exec(sql.toArray(String[]::new));
    // Bob : 32 + 12 + le vrai board_invite créé par Symfony = 45 ; non lues : 1 ordinaire, 3
    // particulières et ce board_invite = 5
  }

  private void takeSnapshot() {
    snapshot.clear();
    String in =
        recipients.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    try (Connection conn = NotifCompatStack.root();
        Statement st = conn.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT id, type, message, is_read, created_at, recipient_id, actor_id, board_id,"
                    + " card_id FROM taskora.notification WHERE recipient_id IN ("
                    + in
                    + ") ORDER BY id")) {
      while (rs.next()) {
        snapshot.add(
            new Row(
                rs.getInt(1),
                rs.getString(2),
                rs.getString(3),
                rs.getInt(4),
                rs.getObject(5, LocalDateTime.class),
                rs.getInt(6),
                (Integer) rs.getObject(7),
                (Integer) rs.getObject(8),
                (Integer) rs.getObject(9)));
      }
    } catch (SQLException e) {
      throw new IllegalStateException(
          "lecture de l'état initial impossible (SQLState " + e.getSQLState() + ")");
    }
    assertThat(snapshot).as("notifications semées").isNotEmpty();
  }

  /** Rétablit à l'identique les notifications des comptes du corpus. */
  void restore() {
    String in =
        recipients.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
    try (Connection conn = NotifCompatStack.root()) {
      conn.setAutoCommit(false);
      try (Statement st = conn.createStatement()) {
        st.execute("DELETE FROM taskora.notification WHERE recipient_id IN (" + in + ")");
      }
      try (PreparedStatement ps =
          conn.prepareStatement(
              "INSERT INTO taskora.notification (id, type, message, is_read, created_at,"
                  + " recipient_id, actor_id, board_id, card_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
        for (Row r : snapshot) {
          ps.setInt(1, r.id());
          ps.setString(2, r.type());
          ps.setString(3, r.message());
          ps.setInt(4, r.read());
          ps.setObject(5, r.createdAt());
          ps.setInt(6, r.recipient());
          ps.setObject(7, r.actor());
          ps.setObject(8, r.board());
          ps.setObject(9, r.card());
          ps.addBatch();
        }
        ps.executeBatch();
      }
      conn.commit();
    } catch (SQLException e) {
      throw new IllegalStateException(
          "rétablissement de l'état initial impossible (SQLState " + e.getSQLState() + ")");
    }
  }

  // ---------------------------------------------------------------- jeu d'un cas

  /**
   * Chemin résolu ; un identifiant négatif de repère {@code …Padded} s'écrit avec un zéro initial.
   */
  String resolve(String path) {
    Matcher m = PLACEHOLDER.matcher(path);
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      Integer id = ids.get(m.group(1));
      assertThat(id).as("repère %s", m.group(1)).isNotNull();
      m.appendReplacement(out, id < 0 ? "0" + (-id) : String.valueOf(id));
    }
    m.appendTail(out);
    return out.toString();
  }

  private RequestSpecification spec(String base, Case c) {
    RequestSpecification s = as(base, null).header("Host", HOST);
    switch (c.as()) {
      case "bob" -> s = s.header("Authorization", "Bearer " + bob.token());
      case "carla" -> s = s.header("Authorization", "Bearer " + carla.token());
      case "dan" -> s = s.header("Authorization", "Bearer " + dan.token());
      case "bad" -> s = s.header("Authorization", "Bearer abc.def.ghi");
      case "basic" -> s = s.header("Authorization", "Basic YWxpY2U6eA==");
      case "empty" -> s = s.header("Authorization", "Bearer ");
      default -> {
        // aucun jeton
      }
    }
    if (c.body() != null) {
      s = s.contentType("application/json").body(c.body());
    }
    return s;
  }

  /** Joue le cas des deux côtés, chacun sur l'état initial ; rend {symfony, notification}. */
  Response[] play(Case c) {
    String path = resolve(c.path());
    if (c.mutates()) {
      restore();
    }
    Response sf = spec(SYMFONY, c).request(c.method(), path);
    if (c.mutates()) {
      restore();
    }
    Response at = spec(NOTIFICATION, c).request(c.method(), path);
    return new Response[] {sf, at};
  }

  // ---------------------------------------------------------------- comparaison

  private static Map<String, String> headers(Response r) {
    Map<String, String> m = new LinkedHashMap<>();
    r.getHeaders().forEach(h -> m.put(h.getName().toLowerCase(Locale.ROOT), h.getValue()));
    return m;
  }

  private static String normalizedType(String contentType) {
    return contentType == null ? null : HeaderNormalizer.compactSemicolons(contentType);
  }

  /**
   * En-têtes comparés : {@code Content-Type}, {@code Cache-Control}, {@code WWW-Authenticate} et
   * présence d'{@code Allow}.
   */
  private static Map<String, String> compared(Response r) {
    Map<String, String> h = headers(r);
    Map<String, String> out = new LinkedHashMap<>();
    out.put("content-type", normalizedType(h.get("content-type")));
    out.put("cache-control", h.get("cache-control"));
    out.put("www-authenticate", h.get("www-authenticate"));
    out.put("allow présent", String.valueOf(h.containsKey("allow")));
    return out;
  }

  /** Statut, en-têtes et arbre JSON du corps identiques (cas comparés). */
  static void assertSame(String label, Response sf, Response at) {
    assertThat(at.statusCode()).as("%s : statut", label).isEqualTo(sf.statusCode());
    assertThat(compared(at)).as("%s : en-têtes", label).isEqualTo(compared(sf));
    assertThat(sameBody(sf.asString(), at.asString()))
        .as("%s : corps Symfony %s / service %s", label, sf.asString(), at.asString())
        .isTrue();
  }

  private static boolean sameBody(String a, String b) {
    if (a.isEmpty() || b.isEmpty()) {
      return a.isEmpty() && b.isEmpty();
    }
    try {
      return NotifCompatStack.JSON.readTree(a).equals(NotifCompatStack.JSON.readTree(b));
    } catch (RuntimeException e) {
      return a.equals(b);
    }
  }

  private static String wall(JsonNode item) {
    return item.get("createdAt").asString().substring(0, 19);
  }

  /**
   * N-DV-8 : mêmes {@code unread} et même nombre d'éléments ; pour chaque suite d'éléments de même
   * seconde, <b>ensembles égaux</b> à Symfony ; l'ordre de notification-service est {@code
   * created_at DESC, id DESC}.
   */
  static void assertListMirror(String label, Response sf, Response at) {
    assertThat(sf.statusCode()).as("%s : Symfony %s", label, sf.asString()).isEqualTo(200);
    assertThat(at.statusCode())
        .as("%s : notification-service %s", label, at.asString())
        .isEqualTo(200);
    assertThat(compared(at)).as("%s : en-têtes", label).isEqualTo(compared(sf));
    JsonNode a = NotifCompatStack.json(sf);
    JsonNode b = NotifCompatStack.json(at);
    assertThat(b.get("unread")).as("%s : unread", label).isEqualTo(a.get("unread"));
    JsonNode left = a.get("items");
    JsonNode right = b.get("items");
    assertThat(right.size()).as("%s : nombre d'éléments", label).isEqualTo(left.size());
    for (int i = 1; i < right.size(); i++) {
      String previous = wall(right.get(i - 1));
      String current = wall(right.get(i));
      int order = previous.compareTo(current);
      assertThat(
              order > 0
                  || (order == 0
                      && right.get(i - 1).get("id").asInt() > right.get(i).get("id").asInt()))
          .as("%s : ordre created_at DESC, id DESC à la position %d", label, i)
          .isTrue();
    }
    int i = 0;
    while (i < left.size()) {
      int j = i;
      while (j < left.size() && wall(left.get(j)).equals(wall(left.get(i)))) {
        j++;
      }
      Set<JsonNode> expected = new HashSet<>();
      Set<JsonNode> actual = new HashSet<>();
      for (int k = i; k < j; k++) {
        expected.add(left.get(k));
        actual.add(right.get(k));
      }
      assertThat(actual)
          .as("%s : éléments de la seconde %s", label, wall(left.get(i)))
          .isEqualTo(expected);
      i = j;
    }
  }

  /**
   * Identifiant visé par le chemin. Hors plage entier 32 bits (EN4, N-DV-10 : 2147483648,
   * 99999999999), aucune notification ne peut correspondre : la valeur neutre 0 est renvoyée. Seul
   * {@code OK_READ} lit cet id, et jamais pour ces cas qui attendent une erreur 404.
   */
  private static Integer idOf(String path) {
    Matcher m = ID_IN_PATH.matcher(path);
    if (!m.find()) {
      return 0;
    }
    try {
      return Integer.valueOf(m.group(1));
    } catch (NumberFormatException outOfIntRange) {
      return 0;
    }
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

  /** Cas rattaché à une divergence : Symfony (main ou corrigé) et la valeur du contrat. */
  void assertDivergence(Case c, Response sf, Response at) {
    if ("N-DV-8".equals(c.divergence())) {
      assertListMirror(c.label(), sf, at);
      return;
    }
    int id = idOf(resolve(c.path()));
    Expect service = c.rule().service();
    assertThat(at.statusCode())
        .as("%s : statut du service (%s)", c.label(), raw(at))
        .isEqualTo(service.status());
    assertThat(service.check().test(raw(at), treeOf(at), id))
        .as("%s : le service doit donner « %s » ; reçu %s", c.label(), service.what(), raw(at))
        .isTrue();
    List<String> accepted = new ArrayList<>();
    boolean symfonyOk = false;
    for (Expect e : c.rule().symfony()) {
      accepted.add(e.what());
      symfonyOk |= sf.statusCode() == e.status() && e.check().test(raw(sf), treeOf(sf), id);
    }
    assertThat(symfonyOk)
        .as(
            "%s (%s) : Symfony doit donner %s ; reçu %d %s",
            c.label(), c.divergence(), accepted, sf.statusCode(), raw(sf))
        .isTrue();
  }
}

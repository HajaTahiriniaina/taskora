package com.taskora.notification.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pile jetable de compatibilité de notification-service ({@code -p taskora-notif-t1-compat},
 * exécutée par Manuel et la CI) : URLs par propriétés système ({@code compat.*}), comptes inscrits
 * par l'API Symfony, notifications synthétiques par JDBC root de la pile jetable ({@code
 * -Dcompat.db.url}, {@code -Dcompat.db.user}, mot de passe dans la variable d'environnement {@code
 * COMPAT_DB_ROOT_PASSWORD}, jamais écrit ni journalisé).
 */
final class NotifCompatStack {
  static final String SYMFONY = System.getProperty("compat.symfony.url", "http://localhost:8081");
  static final String WEB = System.getProperty("compat.web.url", "http://localhost:8080");
  static final String CLAIM = System.getProperty("compat.claim.url", "http://localhost:8088");
  static final String NOTIFICATION =
      System.getProperty("compat.notification.url", "http://localhost:8085");
  static final String DB_URL =
      System.getProperty("compat.db.url", "jdbc:mariadb://localhost:3306/taskora");
  static final String DB_USER = System.getProperty("compat.db.user", "root");
  static final String HOST = "taskora.exemple.test";
  static final String MARKER = "X-Taskora-Backend";
  static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String PASSWORD = "motdepasse-compat-" + UUID.randomUUID();

  private NotifCompatStack() {}

  /** Compte inscrit par Symfony (jeton accepté par les deux amonts). */
  record Account(int id, String email, String name, String token) {}

  static Account register(String name) {
    String email = "notif-compat-" + UUID.randomUUID() + "@exemple.test";
    Response r =
        given()
            .baseUri(SYMFONY)
            .contentType("application/json")
            .body(
                "{\"name\":\""
                    + name
                    + "\",\"email\":\""
                    + email
                    + "\",\"password\":\""
                    + PASSWORD
                    + "\"}")
            .post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    JsonNode b = JSON.readTree(r.asString());
    return new Account(b.get("user").get("id").asInt(), email, name, b.get("token").asString());
  }

  static RequestSpecification as(String base, Account a) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return a == null ? spec : spec.header("Authorization", "Bearer " + a.token());
  }

  static JsonNode json(Response r) {
    String s = r.asString();
    return s == null || s.isEmpty() ? null : JSON.readTree(s);
  }

  /** Connexion root de la pile jetable (mot de passe lu dans l'environnement du job). */
  static Connection root() {
    String password = System.getenv("COMPAT_DB_ROOT_PASSWORD");
    assertThat(password)
        .as("variable COMPAT_DB_ROOT_PASSWORD absente de l'environnement du job compat")
        .isNotBlank();
    try {
      return DriverManager.getConnection(DB_URL, DB_USER, password);
    } catch (SQLException e) {
      // jamais le message : il peut citer l'adresse ou l'utilisateur
      throw new IllegalStateException(
          "connexion JDBC root de la pile jetable impossible (SQLState " + e.getSQLState() + ")");
    }
  }

  /** Exécute des instructions SQL avec le compte root de la pile jetable. */
  static void exec(String... statements) {
    try (Connection c = root();
        java.sql.Statement st = c.createStatement()) {
      for (String sql : statements) {
        st.execute(sql);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec (SQLState " + e.getSQLState() + ")");
    }
  }

  /** Premier entier de la première ligne d'une requête. */
  static long count(String sql) {
    try (Connection c = root();
        java.sql.Statement st = c.createStatement();
        java.sql.ResultSet rs = st.executeQuery(sql)) {
      assertThat(rs.next()).isTrue();
      return rs.getLong(1);
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec (SQLState " + e.getSQLState() + ")");
    }
  }

  /** Littéral SQL échappé (valeurs de test seulement). */
  static String lit(String s) {
    return s == null ? "NULL" : "'" + s.replace("\\", "\\\\").replace("'", "''") + "'";
  }

  /** Carte créée par l'API Symfony (tableau, liste, carte) : {boardId, listId, cardId}. */
  static int[] boardWithCard(Account a, String boardTitle) {
    int board =
        json(as(SYMFONY, a)
                .contentType("application/json")
                .body("{\"title\":\"" + boardTitle + "\"}")
                .post("/api/boards"))
            .get("id")
            .asInt();
    int list =
        json(as(SYMFONY, a)
                .contentType("application/json")
                .body("{\"title\":\"Liste\"}")
                .post("/api/boards/" + board + "/lists"))
            .get("id")
            .asInt();
    int card =
        json(as(SYMFONY, a)
                .contentType("application/json")
                .body("{\"title\":\"Carte\"}")
                .post("/api/lists/" + list + "/cards"))
            .get("id")
            .asInt();
    return new int[] {board, list, card};
  }
}

package com.taskora.imports.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pile jetable de compatibilité d'import-service (job {@code import-compat-t1}) : URLs par
 * propriétés {@code compat.*}, comptes synthétiques inscrits par Symfony, relecture JDBC avec le
 * compte root de la pile (mot de passe dans {@code COMPAT_DB_ROOT_PASSWORD}, jamais écrit).
 */
final class ImportCompatStack {
  static final String SYMFONY = url("compat.symfony.url", "http://localhost:8081");
  static final String WEB = url("compat.web.url", "http://localhost:8080");
  static final String IMPORT = url("compat.import.url", "http://localhost:8086");

  /** Adresse de board-service sur le réseau « backend » : la passe ne la transmet pas. */
  static final String BOARD = url("compat.board.direct.url", "http://board:8080");

  static final String MARKER = "X-Taskora-Backend";
  static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String PASSWORD = "motdepasse-compat-" + UUID.randomUUID();

  private ImportCompatStack() {}

  private static String url(String property, String fallback) {
    return System.getProperty(property, fallback);
  }

  /** Compte inscrit par Symfony : son jeton est accepté par tous les services. */
  record Account(long id, String email, String name, String token) {}

  static Account register(String name) {
    String email = "import-t1-" + UUID.randomUUID() + "@exemple.test";
    Response r =
        given()
            .baseUri(SYMFONY)
            .contentType("application/json")
            .body(
                JSON.writeValueAsString(Map.of("name", name, "email", email, "password", PASSWORD)))
            .post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    JsonNode body = JSON.readTree(r.asString());
    return new Account(
        body.get("user").get("id").asLong(), email, name, body.get("token").asString());
  }

  static RequestSpecification as(String base, Account account) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return account == null ? spec : spec.header("Authorization", "Bearer " + account.token());
  }

  static JsonNode get(String base, Account account, String path) {
    Response r = as(base, account).get(path);
    assertThat(r.statusCode()).as("GET %s : %s", path, r.asString()).isEqualTo(200);
    return JSON.readTree(r.asString());
  }

  static Response importExport(String base, Account account, byte[] export) {
    return as(base, account)
        .multiPart("file", "export.json", export, "application/json")
        .post("/api/import/trello");
  }

  /** Tableau « Voisins » du compte, avec les personnes données : elles deviennent rapprochables. */
  static void neighbours(Account owner, List<Account> others) {
    Response board =
        as(SYMFONY, owner)
            .contentType("application/json")
            .body("{\"title\":\"Voisins\"}")
            .post("/api/boards");
    assertThat(board.statusCode()).as(board.asString()).isEqualTo(201);
    long id = JSON.readTree(board.asString()).get("id").asLong();
    for (Account other : others) {
      Response r =
          as(SYMFONY, owner)
              .contentType("application/json")
              .body(JSON.writeValueAsString(Map.of("email", other.email())))
              .post("/api/boards/" + id + "/members");
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    }
  }

  /** Lignes d'une requête, colonnes dans l'ordre du schéma, valeurs telles qu'écrites. */
  static List<Map<String, String>> rows(String sql, Object... parameters) {
    String password = System.getenv("COMPAT_DB_ROOT_PASSWORD");
    assertThat(password).as("variable COMPAT_DB_ROOT_PASSWORD absente").isNotBlank();
    try (Connection c =
            DriverManager.getConnection(
                url("compat.db.url", "jdbc:mariadb://localhost:3306/taskora"),
                url("compat.db.user", "root"),
                password);
        PreparedStatement st = c.prepareStatement(sql)) {
      for (int i = 0; i < parameters.length; i++) {
        st.setObject(i + 1, parameters[i]);
      }
      try (ResultSet rs = st.executeQuery()) {
        ResultSetMetaData meta = rs.getMetaData();
        List<Map<String, String>> out = new ArrayList<>();
        while (rs.next()) {
          Map<String, String> row = new LinkedHashMap<>();
          for (int i = 1; i <= meta.getColumnCount(); i++) {
            row.put(meta.getColumnLabel(i), rs.getString(i));
          }
          out.add(row);
        }
        return out;
      }
    } catch (SQLException e) {
      // jamais le message : il peut citer l'adresse ou l'utilisateur
      throw new IllegalStateException("SQL de test en échec (SQLState " + e.getSQLState() + ")");
    }
  }

  static long count(String sql, Object... parameters) {
    return Long.parseLong(rows(sql, parameters).getFirst().values().iterator().next());
  }

  static long ownedBoards(Account account) {
    return count("SELECT COUNT(*) FROM board WHERE owner_id = ?", account.id());
  }
}

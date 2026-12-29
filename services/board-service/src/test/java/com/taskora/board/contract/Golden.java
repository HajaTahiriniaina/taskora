package com.taskora.board.contract;

import io.restassured.response.Response;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Contrats figés (SC-RETRAIT-015) : lecture et écriture des fichiers de contract-golden, jeu de
 * données {@code taskora} écrit par Symfony, réponse normalisée et comparaison.
 */
final class Golden {
  static final JsonMapper JSON = JsonMapper.builder().build();

  /** En-têtes de transport hors comparaison (mêmes que les miroirs). */
  private static final Set<String> TRANSPORT =
      Set.of(
          "date",
          "server",
          "x-powered-by",
          "vary",
          "connection",
          "keep-alive",
          "transfer-encoding",
          "content-encoding",
          "content-length",
          "x-taskora-backend");

  private Golden() {}

  static String property(String name) {
    String v = System.getProperty(name);
    if (v == null || v.isBlank()) {
      throw new IllegalStateException("propriété " + name + " absente");
    }
    return v;
  }

  static ObjectNode read(String name) {
    try (InputStream in = Golden.class.getResourceAsStream("/contract-golden/" + name)) {
      if (in == null) {
        throw new AssertionError("contract-golden/" + name + " n'est pas enregistré");
      }
      return (ObjectNode) JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static void write(String name, JsonNode golden) {
    try {
      Path out = Path.of(property("contract.out"));
      Files.createDirectories(out);
      Files.writeString(
          out.resolve(name),
          JSON.writerWithDefaultPrettyPrinter().writeValueAsString(golden) + "\n");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static List<String> tables(Connection c) throws SQLException {
    List<String> out = new ArrayList<>();
    try (Statement s = c.createStatement();
        ResultSet rs =
            s.executeQuery(
                "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'taskora'"
                    + " AND TABLE_NAME <> 'doctrine_migration_versions' ORDER BY TABLE_NAME")) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    return out;
  }

  /** Lignes de toutes les tables taskora, valeurs en texte. */
  static ObjectNode dump(Connection c) throws SQLException {
    ObjectNode out = JSON.createObjectNode();
    for (String table : tables(c)) {
      try (Statement s = c.createStatement();
          ResultSet rs = s.executeQuery("SELECT * FROM taskora.`" + table + "` ORDER BY 1, 2")) {
        ArrayNode rows = out.putArray(table);
        while (rs.next()) {
          ObjectNode row = rows.addObject();
          for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
            row.put(rs.getMetaData().getColumnLabel(i), rs.getString(i));
          }
        }
      }
    }
    return out;
  }

  /** Remplace le contenu des tables taskora par le jeu enregistré. */
  static void load(Connection c, JsonNode data) throws SQLException {
    try (Statement s = c.createStatement()) {
      s.execute("SET FOREIGN_KEY_CHECKS = 0");
      for (String table : tables(c)) {
        s.execute("DELETE FROM taskora.`" + table + "`");
      }
      for (var table : data.properties()) {
        for (JsonNode row : table.getValue()) {
          List<String> columns = new ArrayList<>(row.propertyNames());
          String sql =
              "INSERT INTO taskora.`"
                  + table.getKey()
                  + "` (`"
                  + String.join("`, `", columns)
                  + "`) VALUES ("
                  + "?, ".repeat(columns.size() - 1)
                  + "?)";
          try (PreparedStatement p = c.prepareStatement(sql)) {
            for (int i = 0; i < columns.size(); i++) {
              JsonNode v = row.get(columns.get(i));
              p.setString(i + 1, v.isNull() ? null : v.asString());
            }
            p.executeUpdate();
          }
        }
      }
      s.execute("SET FOREIGN_KEY_CHECKS = 1");
    }
  }

  static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Statut, en-têtes (hors transport) et corps : arbre JSON, texte, ou empreinte. */
  static ObjectNode reply(Response r) {
    ObjectNode out = JSON.createObjectNode();
    out.put("status", r.statusCode());
    ObjectNode headers = out.putObject("headers");
    r.getHeaders().asList().stream()
        .map(h -> h.getName().toLowerCase(Locale.ROOT))
        .filter(n -> !TRANSPORT.contains(n))
        .sorted()
        .distinct()
        .forEach(n -> headers.put(n, r.getHeader(n).replaceAll("[ \t]*;[ \t]*", ";")));
    byte[] body = r.asByteArray();
    String type = r.getContentType() == null ? "" : r.getContentType();
    if (body.length == 0) {
      out.putNull("body");
    } else if (type.contains("json")) {
      out.set("body", JSON.readTree(body));
    } else if (type.startsWith("text/html")) {
      out.put("body", new String(body, StandardCharsets.UTF_8));
    } else {
      out.put("body", "sha256:" + sha256(body) + " " + body.length);
    }
    return out;
  }

  /** Relu comme le fichier : mêmes types de nœuds numériques. */
  private static JsonNode reread(JsonNode node) {
    return node == null ? null : JSON.readTree(JSON.writeValueAsString(node));
  }

  /** Valeur enregistrée de Symfony visée par la divergence D-RETRAIT-LOTS. */
  static final String SYMFONY_CACHE_CONTROL = "no-cache, private";

  /** Valeur des services, exigée à sa place : plus stricte, rien n'est gardé en cache. */
  static final String SERVICE_CACHE_CONTROL = "no-cache, no-store, max-age=0, must-revalidate";

  /** Libellé des observations envoyées sans jeton ({@link BoardCorpus}). */
  static final String ANONYMOUS = " | sans jeton ";

  /**
   * Divergence nommée D-RETRAIT-LOTS : là, et seulement là, où Symfony a enregistré {@code
   * no-cache, private}, la valeur attendue est exactement celle des services. L'en-tête reste
   * comparé, et l'enregistrement n'est pas modifié (copie). La demande sans jeton n'a pas d'écart :
   * board-service y rend la valeur de Symfony, qui reste donc exigée.
   */
  static JsonNode dRetraitLots(JsonNode observations) {
    JsonNode expected = observations.deepCopy();
    for (var observation : expected.properties()) {
      if (!observation.getKey().contains(ANONYMOUS)
          && observation.getValue().get("headers") instanceof ObjectNode headers
          && headers.has("cache-control")
          && SYMFONY_CACHE_CONTROL.equals(headers.get("cache-control").asString())) {
        headers.put("cache-control", SERVICE_CACHE_CONTROL);
      }
    }
    return expected;
  }

  /** Chaque observation enregistrée doit être reproduite, ni plus ni moins. */
  static void assertSame(JsonNode expected, JsonNode actual) {
    Set<String> labels = new LinkedHashSet<>(expected.propertyNames());
    labels.addAll(actual.propertyNames());
    SoftAssertions soft = new SoftAssertions();
    for (String label : labels) {
      soft.assertThat(reread(actual.get(label))).as(label).isEqualTo(expected.get(label));
    }
    soft.assertThat(labels).as("observations").isNotEmpty();
    soft.assertAll();
  }
}

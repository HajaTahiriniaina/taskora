package com.taskora.imports.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * MariaDB des tests d'intégration d'import-service : même image que compose, schéma {@code taskora}
 * généré depuis les migrations Doctrine réelles ({@code schema/taskora-schema.sql}), puis, comme le
 * ferait {@code 10-taskora-init.sh} (à la charge de Manuel), le schéma {@code import}, le compte
 * {@code import} et ses droits, lus dans {@code db/import-grants.sql} (source unique, I-ADR-2).
 * Mots de passe aléatoires, jamais affichés (celui du compte {@code import} est la sentinelle de
 * SC-IMPORT-031/034).
 */
public final class ImportDatabase {
  /** Image de compose ({@code mariadb:11.8@sha256:e1d5…}), digest seul (Testcontainers). */
  public static final String IMAGE =
      "mariadb@sha256:e1d5495f445654134f226f55a41ce0da227116f6f27f283101f405c794d841fc";

  public static final String IMPORT_USER = "import";
  public static final String IMPORT_PASSWORD = Sentinels.DB_PASSWORD;
  public static final String NO_RIGHTS_USER = "import_norights";
  public static final String NO_RIGHTS_PASSWORD = "t" + randomHex();
  private static final String ROOT_PASSWORD = "t" + randomHex();
  private static final String APP_PASSWORD = "t" + randomHex();

  private static MariaDBContainer container;
  private static String initialTaskoraFingerprint;

  private ImportDatabase() {}

  private static String randomHex() {
    byte[] b = new byte[24];
    new SecureRandom().nextBytes(b);
    return HexFormat.of().formatHex(b);
  }

  /** Instructions de {@code db/import-grants.sql} (commentaires {@code --} retirés). */
  public static List<String> grantStatements() {
    try (InputStream in = ImportDatabase.class.getResourceAsStream("/db/import-grants.sql")) {
      String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      List<String> out = new ArrayList<>();
      for (String line : text.split("\n")) {
        String t = line.strip();
        if (!t.isEmpty() && !t.startsWith("--")) {
          out.add(t.endsWith(";") ? t.substring(0, t.length() - 1) : t);
        }
      }
      return out;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @SuppressWarnings("resource")
  public static synchronized MariaDBContainer container() {
    if (container == null) {
      container =
          new MariaDBContainer(DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("mariadb"))
              .withDatabaseName("taskora")
              .withUsername("root")
              .withPassword(ROOT_PASSWORD)
              .withEnv("MARIADB_DATABASE", "taskora")
              .withEnv("MARIADB_ROOT_PASSWORD", ROOT_PASSWORD)
              .withEnv("MARIADB_USER", "taskora")
              .withEnv("MARIADB_PASSWORD", APP_PASSWORD)
              .withCommand(
                  "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
              .withCopyFileToContainer(
                  MountableFile.forClasspathResource("schema/taskora-schema.sql"),
                  "/docker-entrypoint-initdb.d/05-taskora-schema.sql");
      container.start();
      initialTaskoraFingerprint = taskoraSchemaFingerprint();
      List<String> setup = new ArrayList<>();
      setup.add("CREATE DATABASE IF NOT EXISTS `import` CHARACTER SET utf8mb4");
      setup.add("CREATE USER 'import'@'%' IDENTIFIED BY '" + IMPORT_PASSWORD + "'");
      setup.addAll(grantStatements());
      setup.add(
          "CREATE USER '" + NO_RIGHTS_USER + "'@'%' IDENTIFIED BY '" + NO_RIGHTS_PASSWORD + "'");
      setup.add(
          "GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON `import`.* TO"
              + " '"
              + NO_RIGHTS_USER
              + "'@'%'");
      rootExecute(setup);
    }
    return container;
  }

  public static String jdbcUrl(String schema) {
    MariaDBContainer c = container();
    return "jdbc:mariadb://" + c.getHost() + ":" + c.getMappedPort(3306) + "/" + schema;
  }

  /** Variables d'I-ADR-6 pour un contexte Spring de test : compte {@code import}. */
  public static void register(DynamicPropertyRegistry registry) {
    registry.add("IMPORT_DB_URL", () -> jdbcUrl("taskora"));
    registry.add("IMPORT_DB_USER", () -> IMPORT_USER);
    registry.add("IMPORT_DB_PASSWORD", () -> IMPORT_PASSWORD);
  }

  /** Connexion sous le compte donné. */
  public static Connection connection(String user, String password) throws SQLException {
    return DriverManager.getConnection(jdbcUrl("taskora"), user, password);
  }

  /** Connexion sous le compte {@code import}. */
  public static Connection importConnection() throws SQLException {
    return connection(IMPORT_USER, IMPORT_PASSWORD);
  }

  /** Connexion root (préparation et contrôle des données de test seulement). */
  public static Connection rootConnection() throws SQLException {
    return connection("root", ROOT_PASSWORD);
  }

  public static void rootExecute(List<String> statements) {
    try (Connection c = rootConnection();
        Statement s = c.createStatement()) {
      for (String sql : statements) {
        s.execute(sql);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  public static List<Map<String, Object>> query(String sql, Object... args) {
    try (Connection c = rootConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      try (ResultSet rs = ps.executeQuery()) {
        List<Map<String, Object>> rows = new ArrayList<>();
        ResultSetMetaData meta = rs.getMetaData();
        while (rs.next()) {
          Map<String, Object> row = new LinkedHashMap<>();
          for (int i = 1; i <= meta.getColumnCount(); i++) {
            row.put(meta.getColumnLabel(i), rs.getObject(i));
          }
          rows.add(row);
        }
        return rows;
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  public static long count(String sql, Object... args) {
    Object v = query(sql, args).getFirst().values().iterator().next();
    return v == null ? 0 : ((Number) v).longValue();
  }

  /** Empreinte de la structure de {@code taskora} : COLUMNS, STATISTICS, tables et clés. */
  public static String taskoraSchemaFingerprint() {
    StringBuilder sb = new StringBuilder();
    for (String sql :
        List.of(
            "SELECT TABLE_NAME, ENGINE, TABLE_COLLATION FROM information_schema.TABLES"
                + " WHERE TABLE_SCHEMA = 'taskora' ORDER BY TABLE_NAME",
            "SELECT TABLE_NAME, COLUMN_NAME, ORDINAL_POSITION, COLUMN_TYPE, IS_NULLABLE,"
                + " COLUMN_DEFAULT, COLLATION_NAME, EXTRA FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = 'taskora' ORDER BY TABLE_NAME, ORDINAL_POSITION",
            "SELECT TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME, NON_UNIQUE"
                + " FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = 'taskora'"
                + " ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX",
            "SELECT CONSTRAINT_NAME, TABLE_NAME, REFERENCED_TABLE_NAME, UPDATE_RULE, DELETE_RULE"
                + " FROM information_schema.REFERENTIAL_CONSTRAINTS"
                + " WHERE CONSTRAINT_SCHEMA = 'taskora' ORDER BY CONSTRAINT_NAME",
            "SELECT TRIGGER_NAME FROM information_schema.TRIGGERS"
                + " WHERE TRIGGER_SCHEMA = 'taskora' ORDER BY TRIGGER_NAME")) {
      for (Map<String, Object> row : query(sql)) {
        sb.append(row.values()).append('\n');
      }
    }
    return sb.toString();
  }

  /** Empreinte prise juste après la création du conteneur, avant tout démarrage du service. */
  public static String initialTaskoraFingerprint() {
    container();
    return initialTaskoraFingerprint;
  }
}

package com.taskora.notification.support;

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
 * MariaDB des tests d'intégration de notification-service : même image et même digest que compose,
 * schéma {@code taskora} généré depuis les migrations Doctrine réelles ({@code
 * schema/taskora-schema.sql}, par {@code docker/mariadb/tools/taskora-schema.sh}), puis le VRAI
 * script d'init livré ({@code docker/mariadb/initdb.d/10-taskora-init.sh}), qui doit créer le
 * schéma et le compte {@code notification} avec exactement les droits de notification-migration.md
 * §3. Mots de passe aléatoires, jamais affichés (celui du compte {@code notification} est la
 * sentinelle de SC-NOTIF-017).
 */
public final class NotificationDatabase {
  /** Image de compose ({@code mariadb:11.8@sha256:e1d5…}), digest seul (Testcontainers). */
  public static final String IMAGE =
      "mariadb@sha256:e1d5495f445654134f226f55a41ce0da227116f6f27f283101f405c794d841fc";

  /** Mode 0755 du script d'init copié. */
  private static final int INIT_SCRIPT_MODE = 493;

  public static final String NOTIFICATION_USER = "notification";
  public static final String NOTIFICATION_PASSWORD = Sentinels.DB_PASSWORD;
  private static final String ROOT_PASSWORD = randomSecret();
  private static final String IDENTITY_PASSWORD = randomSecret();
  private static final String BOARD_PASSWORD = randomSecret();
  private static final String ATTACHMENT_PASSWORD = randomSecret();
  private static final String APP_PASSWORD = randomSecret();

  private static MariaDBContainer container;
  private static String initialTaskoraFingerprint;

  private NotificationDatabase() {}

  private static String randomSecret() {
    byte[] b = new byte[24];
    new SecureRandom().nextBytes(b);
    return "t" + HexFormat.of().formatHex(b);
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
              .withEnv("IDENTITY_DB_PASSWORD", IDENTITY_PASSWORD)
              .withEnv("BOARD_DB_PASSWORD", BOARD_PASSWORD)
              .withEnv("BOARD_GRANT_COMMENT_FILES", "off")
              .withEnv("ATTACHMENT_DB_PASSWORD", ATTACHMENT_PASSWORD)
              .withEnv("NOTIFICATION_DB_PASSWORD", NOTIFICATION_PASSWORD)
              .withCommand(
                  "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
              .withCopyFileToContainer(
                  MountableFile.forClasspathResource("schema/taskora-schema.sql"),
                  "/docker-entrypoint-initdb.d/05-taskora-schema.sql")
              .withCopyFileToContainer(
                  MountableFile.forHostPath(
                      "../../docker/mariadb/initdb.d/10-taskora-init.sh", INIT_SCRIPT_MODE),
                  "/docker-entrypoint-initdb.d/10-taskora-init.sh");
      container.start();
      initialTaskoraFingerprint = taskoraSchemaFingerprint();
    }
    return container;
  }

  public static String jdbcUrl(String schema) {
    MariaDBContainer c = container();
    return "jdbc:mariadb://" + c.getHost() + ":" + c.getMappedPort(3306) + "/" + schema;
  }

  /** Variables de N-ADR-7 pour un contexte Spring de test : compte {@code notification}. */
  public static void register(DynamicPropertyRegistry registry) {
    registry.add("NOTIFICATION_DB_URL", () -> jdbcUrl("taskora"));
    registry.add("NOTIFICATION_DB_USER", () -> NOTIFICATION_USER);
    registry.add("NOTIFICATION_DB_PASSWORD", () -> NOTIFICATION_PASSWORD);
  }

  /** Connexion sous le compte {@code notification}. */
  public static Connection notificationConnection() throws SQLException {
    return DriverManager.getConnection(
        jdbcUrl("taskora"), NOTIFICATION_USER, NOTIFICATION_PASSWORD);
  }

  /** Connexion root (préparation et contrôle des données de test seulement). */
  public static Connection rootConnection() throws SQLException {
    return DriverManager.getConnection(jdbcUrl("taskora"), "root", ROOT_PASSWORD);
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

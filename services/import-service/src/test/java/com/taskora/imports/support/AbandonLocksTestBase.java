package com.taskora.imports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.context.annotation.Import;

/**
 * « Laisser sur Trello » face à d'autres écritures : portes SQL ({@link JdbcGates}), transactions
 * tierces tenues ouvertes par root, et une file de 5 000 lignes comme dans la revue de T2.
 */
@Import(JdbcGates.class)
public abstract class AbandonLocksTestBase extends AbandonTestBase {
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  @BeforeEach
  void openGates() {
    JdbcGates.reset();
  }

  @AfterEach
  void closeGates() {
    JdbcGates.reset();
    executor.close();
  }

  protected CompletableFuture<HttpResponse<String>> async(Supplier<HttpResponse<String>> call) {
    return CompletableFuture.supplyAsync(call, executor);
  }

  /** Réponse attendue en 200, sans aucune erreur SQL dans le service. */
  protected static void assertOk(CompletableFuture<HttpResponse<String>> request) {
    HttpResponse<String> r = request.orTimeout(120, TimeUnit.SECONDS).join();
    assertNoSqlError();
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
  }

  protected static void assertNoSqlError() {
    assertThat(JdbcGates.errors()).as("erreurs SQL reçues par le service").isEmpty();
  }

  /** {@code count} lignes du tableau 7002, numérotées à partir de {@code from}. */
  protected static void otherBoardFiles(int from, int count) {
    StringBuilder sql =
        new StringBuilder(
            "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover,"
                + " status, board_id, card_id) VALUES ");
    for (int n = from; n < from + count; n++) {
      sql.append(n == from ? "" : ",")
          .append("('")
          .append(trelloId(n))
          .append("','")
          .append(fileUrl(n))
          .append("','f")
          .append(n)
          .append(".bin',10,'2026-05-04 12:34:56',0,'pending',7002,70020)");
    }
    ImportDatabase.rootExecute(List.of(sql.toString()));
  }

  /**
   * File de 5 000 lignes : {@code mine} en attente sur 7001, entourées de lignes de 7002 ;
   * statistiques à jour pour que le plan d'exécution ne dépende pas du moment.
   */
  protected static void largeQueue(int mine) {
    otherBoardFiles(10_000, 2_000);
    files(1, mine, "pending", 10);
    otherBoardFiles(20_000, 3_000 - mine);
    analyze();
  }

  /**
   * Statistiques des prises posées à l'instant : le plan des écritures de prise ne dépend pas du
   * passage du calcul automatique de MariaDB.
   */
  protected static void analyzeClaims() {
    ImportDatabase.query("ANALYZE TABLE `import`.file_claim");
  }

  protected static void analyze() {
    ImportDatabase.query("ANALYZE TABLE taskora.trello_import_file");
  }

  protected static long fileId(int n) {
    return ImportDatabase.count(
        "SELECT id FROM taskora.trello_import_file WHERE trello_id = ?", trelloId(n));
  }

  /** Écriture d'une ligne de 7002 : mise à jour d'une ligne présente, ou nouvelle ligne. */
  protected static String otherBoardWrite(String kind) {
    return "UPDATE".equals(kind)
        ? "UPDATE taskora.trello_import_file SET error = 'tiers' WHERE board_id = 7002 AND"
            + " trello_id = '"
            + trelloId(10_000)
            + "'"
        : "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover,"
            + " status, board_id, card_id) VALUES ('"
            + trelloId(90_000)
            + "', '"
            + fileUrl(90_000)
            + "', 'neuf.bin', 10, '2026-05-04 12:34:56', 0, 'pending', 7002, 70020)";
  }

  /** Transaction tierce non validée : ses verrous tiennent jusqu'à la fermeture (annulation). */
  protected static Connection openTransaction(String sql) {
    try {
      Connection c = ImportDatabase.rootConnection();
      c.setAutoCommit(false);
      try (Statement s = c.createStatement()) {
        s.execute(sql);
      }
      return c;
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  /**
   * Vue de lecture tenue ouverte : InnoDB garde les prises supprimées (non purgées), que les
   * parcours suivants verrouillent encore. Sans elle, le résultat dépendrait du moment de la purge.
   */
  protected static Connection holdPurge() {
    return openTransaction("START TRANSACTION WITH CONSISTENT SNAPSHOT");
  }

  protected static void rollback(Connection c) {
    try (c) {
      c.rollback();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Écrit sans attendre plus de 1 s un verrou : nul si l'écriture passe, sinon l'erreur SQL. */
  protected static @Nullable String writeWithoutWaiting(String sql) {
    try (Connection c = ImportDatabase.rootConnection();
        Statement s = c.createStatement()) {
      s.execute("SET SESSION innodb_lock_wait_timeout = 1");
      s.execute(sql);
      return null;
    } catch (SQLException e) {
      return e.getErrorCode() + " " + e.getMessage();
    }
  }
}

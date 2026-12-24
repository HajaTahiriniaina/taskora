package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.VerifyFileInvariantsPort;
import com.taskora.imports.domain.trello.TrelloFileUrl;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Invariants V-I1, V-I3, V-I4 et V-I7 (cadrage §8), lecture seule. Le motif des URL est celui du
 * domaine, appliqué en Java : la collation de la colonne est insensible à la casse.
 */
public class JdbcFileInvariants implements VerifyFileInvariantsPort {
  private static final int FETCH_SIZE = 500;

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC (compte {@code import})
   */
  public JdbcFileInvariants(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<String, Long> counters() {
    Map<String, Long> out = new LinkedHashMap<>();
    out.put(
        "V-I1.done_sans_piece_jointe",
        count(
            "SELECT COUNT(*) FROM trello_import_file"
                + " WHERE status = 'done' AND attachment_id IS NULL"));
    out.put(
        "V-I3.statut_inconnu",
        count(
            "SELECT COUNT(*) FROM trello_import_file"
                + " WHERE BINARY status NOT IN ('pending', 'done', 'failed')"));
    out.put("V-I4.url_hors_motif", urlsOutOfPattern());
    out.put(
        "V-I7.prises_expirees",
        count(
            "SELECT COUNT(*) FROM `import`.file_claim"
                + " WHERE claimed_until < UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE"));
    return out;
  }

  private long urlsOutOfPattern() {
    long[] found = {0};
    jdbc.sql("SELECT url FROM trello_import_file")
        .withFetchSize(FETCH_SIZE)
        .query(rs -> {
          if (!TrelloFileUrl.isTrelloFileUrl(Objects.toString(rs.getString(1), ""))) {
            found[0]++;
          }
        });
    return found[0];
  }

  private long count(String sql) {
    return Objects.requireNonNull(jdbc.sql(sql).query(Long.class).single(), "COUNT(*)");
  }
}

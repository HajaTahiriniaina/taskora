package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.InvariantQueryPort;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Compteurs d'invariants (A-ATT-15), lecture seule : nombres seulement, la comparaison de motif se
 * fait en binaire (la collation des colonnes est insensible à la casse).
 */
public class JdbcInvariantQuery implements InvariantQueryPort {
  private static final String PATTERN =
      "^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}(\\.(png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})\\z";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcInvariantQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<String, Long> counters() {
    Map<String, Long> out = new LinkedHashMap<>();
    out.put("V-ATT1.storage_key_hors_motif", outOfPattern("storage_key"));
    out.put("V-ATT1.thumb_key_hors_motif", outOfPattern("thumb_key"));
    out.put("V-ATT1.preview_key_hors_motif", outOfPattern("preview_key"));
    out.put("V-ATT2.miniatures_partagees", shared("thumb_key"));
    out.put("V-ATT2.apercus_partages", shared("preview_key"));
    out.put("V-ATT4.tailles_negatives", count("SELECT COUNT(*) FROM attachment WHERE size < 0"));
    out.put(
        "V-ATT5.outbox_pending_1min",
        count(
            "SELECT COUNT(*) FROM attachment.outbox_message WHERE status = 'PENDING'"
                + " AND available_at < UTC_TIMESTAMP(6) - INTERVAL 1 MINUTE"));
    out.put(
        "V-ATT5.outbox_failed",
        count("SELECT COUNT(*) FROM attachment.outbox_message WHERE status = 'FAILED'"));
    return out;
  }

  /** Le nom de colonne vient d'une liste fermée de ce fichier : jamais d'entrée externe. */
  private long outOfPattern(String column) {
    return jdbc.sql(
            "SELECT COUNT(*) FROM attachment WHERE "
                + column
                + " IS NOT NULL AND "
                + column
                + " COLLATE utf8mb4_bin NOT REGEXP ?")
        .param(PATTERN)
        .query(Long.class)
        .single();
  }

  private long shared(String column) {
    return count(
        "SELECT COUNT(*) FROM (SELECT "
            + column
            + " FROM attachment WHERE "
            + column
            + " IS NOT NULL GROUP BY "
            + column
            + " HAVING COUNT(*) > 1) shared");
  }

  private long count(String sql) {
    return jdbc.sql(sql).query(Long.class).single();
  }
}

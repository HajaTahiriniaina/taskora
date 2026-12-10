package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.InvariantQueryPort;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Compteurs d'invariants (A-ATT-15), lecture seule : nombres seulement, la comparaison de motif se
 * fait en binaire (la collation des colonnes est insensible à la casse).
 */
public class JdbcInvariantQuery implements InvariantQueryPort {
  private static final String PATTERN =
      "^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}(\\.(png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})\\z";

  private static final String OUT_STORAGE =
      "SELECT COUNT(*) FROM attachment WHERE storage_key IS NOT NULL"
          + " AND storage_key COLLATE utf8mb4_bin NOT REGEXP ?";
  private static final String OUT_THUMB =
      "SELECT COUNT(*) FROM attachment WHERE thumb_key IS NOT NULL"
          + " AND thumb_key COLLATE utf8mb4_bin NOT REGEXP ?";
  private static final String OUT_PREVIEW =
      "SELECT COUNT(*) FROM attachment WHERE preview_key IS NOT NULL"
          + " AND preview_key COLLATE utf8mb4_bin NOT REGEXP ?";
  private static final String SHARED_THUMB =
      "SELECT COUNT(*) FROM (SELECT thumb_key FROM attachment WHERE thumb_key IS NOT NULL"
          + " GROUP BY thumb_key HAVING COUNT(*) > 1) shared";
  private static final String SHARED_PREVIEW =
      "SELECT COUNT(*) FROM (SELECT preview_key FROM attachment WHERE preview_key IS NOT NULL"
          + " GROUP BY preview_key HAVING COUNT(*) > 1) shared";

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
    out.put("V-ATT1.storage_key_hors_motif", outOfPattern(OUT_STORAGE));
    out.put("V-ATT1.thumb_key_hors_motif", outOfPattern(OUT_THUMB));
    out.put("V-ATT1.preview_key_hors_motif", outOfPattern(OUT_PREVIEW));
    out.put("V-ATT2.miniatures_partagees", count(SHARED_THUMB));
    out.put("V-ATT2.apercus_partages", count(SHARED_PREVIEW));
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

  private long outOfPattern(String sql) {
    return Objects.requireNonNull(
        jdbc.sql(sql).param(PATTERN).query(Long.class).single(), "COUNT(*)");
  }

  private long count(String sql) {
    return Objects.requireNonNull(jdbc.sql(sql).query(Long.class).single(), "COUNT(*)");
  }
}

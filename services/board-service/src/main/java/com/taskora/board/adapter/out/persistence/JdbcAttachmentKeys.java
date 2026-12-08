package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.AttachmentKeysPort;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Clés de stockage déjà présentes dans {@code attachment}, toutes cartes ({@code
 * AttachmentRepository::namesByKey}) : une requête {@code IN (…)} à paramètres liés, comparée par
 * MariaDB selon la collation de la colonne ({@code utf8mb4_unicode_ci}). Lecture seule (droit
 * {@code SELECT}).
 */
public class JdbcAttachmentKeys implements AttachmentKeysPort {
  private final JdbcClient jdbc;

  public JdbcAttachmentKeys(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Set<String> existing(Collection<String> keys) {
    if (keys.isEmpty()) {
      return Set.of();
    }
    List<String> distinct = List.copyOf(new LinkedHashSet<>(keys));
    String placeholders = distinct.stream().map(k -> "?").collect(Collectors.joining(", "));
    List<String> stored =
        jdbc.sql("SELECT storage_key FROM attachment WHERE storage_key IN (" + placeholders + ")")
            .params(distinct)
            .query((rs, n) -> SqlRows.text(rs, "storage_key"))
            .list();
    return Set.copyOf(stored);
  }
}

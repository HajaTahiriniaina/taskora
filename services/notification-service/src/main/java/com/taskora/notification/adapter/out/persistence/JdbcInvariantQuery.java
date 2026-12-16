package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.InvariantQueryPort;
import com.taskora.notification.domain.model.EndpointAllowlist;
import com.taskora.notification.domain.model.NotificationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Compteurs V-N1 à V-N5 (N-ADR-11 point 4), lecture seule : nombres seulement. V-N4 est calculé en
 * Java ligne à ligne ; les endpoints et les clés lus ne sortent jamais de cette classe. {@code \z}
 * : ancrage strict, un saut de ligne final est hors motif.
 */
public final class JdbcInvariantQuery implements InvariantQueryPort {
  private static final Pattern P256DH = Pattern.compile("^[A-Za-z0-9_=-]{20,200}\\z");
  private static final Pattern AUTH = Pattern.compile("^[A-Za-z0-9_=-]{8,100}\\z");

  private static final String UNKNOWN_TYPE =
      "SELECT COUNT(*) FROM notification WHERE BINARY type NOT IN (:types)";
  private static final String CARD_WITHOUT_BOARD =
      "SELECT COUNT(*) FROM notification WHERE card_id IS NOT NULL AND board_id IS NULL";
  private static final String CARD_OF_OTHER_BOARD =
      "SELECT COUNT(*) FROM notification n JOIN card c ON c.id = n.card_id"
          + " WHERE c.board_id <> n.board_id";
  private static final String WRONG_HASH =
      "SELECT COUNT(*) FROM push_subscription WHERE BINARY endpoint_hash <> SHA2(endpoint, 256)";
  private static final String SUBSCRIPTIONS =
      "SELECT endpoint, p256dh, auth FROM push_subscription";
  private static final String DUPLICATES =
      "SELECT COUNT(*) FROM notification n WHERE EXISTS (SELECT 1 FROM notification o"
          + " WHERE o.id < n.id AND o.recipient_id = n.recipient_id"
          + " AND BINARY o.type = BINARY n.type AND BINARY o.message = BINARY n.message"
          + " AND o.board_id <=> n.board_id AND o.card_id <=> n.card_id"
          + " AND ABS(TIMESTAMPDIFF(SECOND, o.created_at, n.created_at)) < 5)";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC (session en lecture seule)
   */
  public JdbcInvariantQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<String, Long> counters() {
    List<String> types =
        Arrays.stream(NotificationType.values()).map(NotificationType::value).toList();
    SubscriptionCounter subscriptions = new SubscriptionCounter();
    jdbc.sql(SUBSCRIPTIONS).query(subscriptions);

    Map<String, Long> out = new LinkedHashMap<>();
    out.put(
        "V-N1.type_inconnu",
        Objects.requireNonNull(
            jdbc.sql(UNKNOWN_TYPE).param("types", types).query(Long.class).single()));
    out.put("V-N2.carte_sans_tableau", count(CARD_WITHOUT_BOARD));
    out.put("V-N2.carte_autre_tableau", count(CARD_OF_OTHER_BOARD));
    out.put("V-N3.hachage_faux", count(WRONG_HASH));
    out.put("V-N4.endpoint_hors_liste", subscriptions.outOfList);
    out.put("V-N4.cles_hors_motif", subscriptions.keysOutOfPattern);
    out.put("V-N5.doublons_5s", count(DUPLICATES));
    return out;
  }

  private long count(String sql) {
    return Objects.requireNonNull(jdbc.sql(sql).query(Long.class).single());
  }

  /** Compte V-N4 ligne à ligne, sans rien conserver d'autre que deux nombres. */
  private static final class SubscriptionCounter implements RowCallbackHandler {
    private long outOfList;
    private long keysOutOfPattern;

    @Override
    public void processRow(ResultSet rs) throws SQLException {
      String endpoint = rs.getString("endpoint");
      if (endpoint == null || !EndpointAllowlist.isAllowed(endpoint)) {
        outOfList++;
      }
      if (!matches(P256DH, rs.getString("p256dh")) || !matches(AUTH, rs.getString("auth"))) {
        keysOutOfPattern++;
      }
    }

    private static boolean matches(Pattern pattern, @Nullable String value) {
      return value != null && pattern.matcher(value).matches();
    }
  }
}

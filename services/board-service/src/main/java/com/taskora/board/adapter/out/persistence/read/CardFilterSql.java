package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.domain.model.CardFilter;
import com.taskora.board.domain.model.CardFilter.Due;
import com.taskora.board.domain.model.PhpJsonEncoder;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Traduction d'un {@link CardFilter} en conditions SQL sur l'alias {@code c} de {@code card}
 * (B-ADR-14 point 5) : le texte SQL n'est assemblé que de <b>fragments constants</b> ; toute valeur
 * venue de la requête (mot-clé, identifiants, valeurs de champ, clé de champ) est une valeur
 * <b>liée</b>, jamais concaténée ; les alias des sous-requêtes ({@code cv0}, {@code cv1}…) sont
 * générés par un compteur, jamais tirés de l'entrée. OU dans une section, ET entre sections. Les
 * comparaisons de texte sont celles de MariaDB (collation des colonnes) ; {@code due} est comparé à
 * maintenant en UTC (E31).
 */
final class CardFilterSql {
  private static final String ASSIGNED_TO_ME =
      "EXISTS (SELECT 1 FROM card_assignee ma WHERE ma.card_id = c.id AND ma.user_id = :mine)";
  private static final String NO_ASSIGNEE =
      "NOT EXISTS (SELECT 1 FROM card_assignee na WHERE na.card_id = c.id)";
  private static final String ASSIGNED_TO_ANY =
      "EXISTS (SELECT 1 FROM card_assignee ms WHERE ms.card_id = c.id"
          + " AND ms.user_id IN (:members))";
  private static final String NO_LABEL =
      "NOT EXISTS (SELECT 1 FROM card_label nl WHERE nl.card_id = c.id)";
  private static final String HAS_ANY_LABEL =
      "EXISTS (SELECT 1 FROM card_label ls WHERE ls.card_id = c.id AND ls.label_id IN (:labels))";
  private static final String KEYWORD =
      "(c.title LIKE :q OR c.description LIKE :q"
          + " OR EXISTS (SELECT 1 FROM card_label kcl JOIN label kl ON kl.id = kcl.label_id"
          + " WHERE kcl.card_id = c.id AND kl.name LIKE :q)"
          + " OR EXISTS (SELECT 1 FROM card_assignee kca JOIN `user` ka ON ka.id = kca.user_id"
          + " WHERE kca.card_id = c.id AND (ka.name LIKE :q OR ka.email LIKE :q))"
          + " OR EXISTS (SELECT 1 FROM custom_field_value kv"
          + " WHERE kv.card_id = c.id AND kv.value LIKE :q)";
  private static final String KEYWORD_NUMBER = " OR c.number = :qnum";

  private final StringBuilder where = new StringBuilder();
  private final Map<String, Object> parameters = new LinkedHashMap<>();

  private CardFilterSql() {}

  /**
   * Traduit le filtre.
   *
   * @param filter filtre normalisé
   * @param caller appelant (pour {@code mine})
   * @param now maintenant
   * @return conditions et valeurs liées
   */
  static CardFilterSql of(CardFilter filter, int caller, Instant now) {
    CardFilterSql sql = new CardFilterSql();
    sql.keyword(filter);
    sql.assignees(filter, caller);
    sql.labels(filter);
    switch (filter.status()) {
      case DONE -> sql.and("c.completed = 1");
      case OPEN -> sql.and("c.completed = 0");
      case null -> {
        // aucun statut demandé
      }
    }
    sql.due(filter.due(), now);
    sql.customFields(filter.customFields());
    return sql;
  }

  /**
   * Conditions à ajouter après {@code WHERE …} : vide ou {@code " AND (…) AND (…)"}.
   *
   * @return fragment SQL constant
   */
  String where() {
    return where.toString();
  }

  /**
   * Valeurs liées (noms fixes ou générés).
   *
   * @return valeurs par nom de paramètre
   */
  Map<String, Object> parameters() {
    return parameters;
  }

  private void and(String condition) {
    where.append(" AND ").append(condition);
  }

  private void keyword(CardFilter filter) {
    if (filter.q().isEmpty()) {
      return;
    }
    parameters.put("q", CardFilter.likePattern(filter.q()));
    var number = filter.numberQuery();
    if (number.isPresent()) {
      parameters.put("qnum", number.getAsInt());
      and(KEYWORD + KEYWORD_NUMBER + ")");
    } else {
      and(KEYWORD + ")");
    }
  }

  private void assignees(CardFilter filter, int caller) {
    List<String> any = new ArrayList<>();
    if (filter.mine()) {
      parameters.put("mine", caller);
      any.add(ASSIGNED_TO_ME);
    }
    if (filter.noMember()) {
      any.add(NO_ASSIGNEE);
    }
    if (!filter.members().isEmpty()) {
      parameters.put("members", filter.members());
      any.add(ASSIGNED_TO_ANY);
    }
    anyOf(any);
  }

  private void labels(CardFilter filter) {
    List<String> any = new ArrayList<>();
    if (filter.noLabel()) {
      any.add(NO_LABEL);
    }
    if (!filter.labels().isEmpty()) {
      parameters.put("labels", filter.labels());
      any.add(HAS_ANY_LABEL);
    }
    anyOf(any);
  }

  private void due(List<Due> buckets, Instant now) {
    if (buckets.isEmpty()) {
      return;
    }
    LocalDateTime nowUtc = LegacyClock.toUtcWall(now);
    List<String> any = new ArrayList<>();
    for (Due due : buckets) {
      any.add(
          switch (due) {
            case NONE -> "c.due_date IS NULL";
            case OVERDUE -> {
              parameters.put("now", nowUtc);
              yield "(c.due_date < :now AND c.completed = 0)";
            }
            case DAY -> upcoming("in1d", nowUtc, 1);
            case WEEK -> upcoming("in7d", nowUtc, 7);
            case MONTH -> upcoming("in30d", nowUtc, 30);
          });
    }
    anyOf(any);
  }

  /** Maintenant ≤ échéance &lt; maintenant + {@code days} jours : bornes liées. */
  private String upcoming(String limitName, LocalDateTime nowUtc, int days) {
    parameters.put("now", nowUtc);
    parameters.put(limitName, nowUtc.plusDays(days));
    return "(c.due_date >= :now AND c.due_date < :" + limitName + ")";
  }

  /** Valeurs stockées en JSON : {@code true} tel quel, sinon la chaîne encodée comme PHP. */
  private void customFields(Map<Long, List<String>> fields) {
    int index = 0;
    for (Map.Entry<Long, List<String>> field : fields.entrySet()) {
      String alias = "cv" + index;
      String fieldParam = "cf" + index + "f";
      String valuesParam = "cf" + index + "v";
      parameters.put(fieldParam, field.getKey());
      parameters.put(valuesParam, field.getValue().stream().map(CardFilterSql::encoded).toList());
      and(
          "c.id IN (SELECT "
              + alias
              + ".card_id FROM custom_field_value "
              + alias
              + " WHERE "
              + alias
              + ".field_id = :"
              + fieldParam
              + " AND "
              + alias
              + ".value IN (:"
              + valuesParam
              + "))");
      index++;
    }
  }

  private static String encoded(String value) {
    if ("true".equals(value)) {
      return "true";
    }
    try {
      return PhpJsonEncoder.encode(value);
    } catch (IllegalArgumentException e) {
      // json_encode échoue sur une chaîne UTF-8 invalide : aucune valeur stockée ne correspond
      return "";
    }
  }

  private void anyOf(List<String> conditions) {
    if (!conditions.isEmpty()) {
      and("(" + String.join(" OR ", conditions) + ")");
    }
  }
}

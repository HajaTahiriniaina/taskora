package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Aides du lot C (lectures T2 : pages, chargement groupé, filtres, archives, corbeille) : bornes
 * {@code x-sql-queries} lues dans le contrat, insertions SQL de volume, et oracle des filtres
 * calculé EN MÉMOIRE à partir des lignes de la base (jamais à partir d'une réponse de
 * board-service). Aucune écriture hors des aides {@code insert*} (compte root, hors API).
 */
public final class LotCReads {
  private LotCReads() {}

  // ------------------------------------------------------------------ bornes du contrat

  /**
   * Borne {@code x-sql-queries.total} de l'opération (résolution de l'utilisateur comprise), lue
   * dans le contrat OpenAPI : le test suit le contrat, pas une copie du nombre.
   *
   * @param operationId opération du contrat (ex. {@code listCards})
   * @return borne totale
   */
  public static int sqlTotalBound(String operationId) {
    return sqlBound(operationId, "total");
  }

  /**
   * Borne {@code x-sql-queries.useCase} de l'opération (cas d'utilisation seul).
   *
   * @param operationId opération du contrat
   * @return borne du cas d'utilisation
   */
  public static int sqlUseCaseBound(String operationId) {
    return sqlBound(operationId, "useCase");
  }

  private static int sqlBound(String operationId, String key) {
    String yaml;
    try {
      yaml = Files.readString(OpenApiContracts.PUBLIC);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    int at = yaml.indexOf("operationId: " + operationId + "\n");
    assertThat(at).as("opération %s absente du contrat", operationId).isNotNegative();
    String after = yaml.substring(at);
    int next = after.indexOf("operationId: ", 10);
    String block = next < 0 ? after : after.substring(0, next);
    Matcher m =
        Pattern.compile("x-sql-queries:\\s*\\{\\s*useCase:\\s*(\\d+),\\s*total:\\s*(\\d+)\\s*}")
            .matcher(block);
    assertThat(m.find()).as("x-sql-queries absent de l'opération %s", operationId).isTrue();
    return Integer.parseInt(m.group("total".equals(key) ? 2 : 1));
  }

  // ------------------------------------------------------------------ SQL de volume

  /** Chiffres 0 à 9 (table dérivée). */
  private static final String DIGITS =
      "(SELECT 0 AS d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4"
          + " UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL"
          + " SELECT 9)";

  /**
   * Table dérivée des entiers 1 à {@code count} (≤ 10 000), matérialisée une seule fois grâce au
   * {@code LIMIT} : colonne {@code n}. À utiliser comme {@code FROM <nums(30)> x}.
   *
   * @param count nombre de lignes
   * @return fragment SQL (constantes uniquement)
   */
  public static String nums(int count) {
    if (count < 1 || count > 10_000) {
      throw new IllegalArgumentException("count hors [1, 10000] : " + count);
    }
    return "(SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d + 1 AS n FROM "
        + DIGITS
        + " a CROSS JOIN "
        + DIGITS
        + " b CROSS JOIN "
        + DIGITS
        + " c CROSS JOIN "
        + DIGITS
        + " e ORDER BY n LIMIT "
        + count
        + ")";
  }

  /** Colonnes de {@code card} dans l'ordre des insertions de ce lot. */
  private static final String CARD_COLUMNS =
      "id, title, description, position, due_date, completed, cover, priority, created_at, list_id,"
          + " created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at,"
          + " deleted_by_id";

  /**
   * Insère une liste du tableau.
   *
   * @param boardId tableau
   * @param id identifiant de la liste
   * @param title titre
   * @param position position
   * @param archivedAt instant d'archivage (heure murale de Paris, {@code yyyy-MM-dd HH:mm:ss}) ou
   *     {@code null}
   * @param deletedAt instant de mise à la corbeille ou {@code null}
   */
  public static void insertList(
      int boardId, int id, String title, int position, String archivedAt, String deletedAt) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
            + " deleted_at, deleted_by_id) VALUES (?, ?, ?, NULL, ?, ?, ?, ?)",
        id,
        title,
        position,
        boardId,
        archivedAt,
        deletedAt,
        deletedAt == null ? null : Fixture.ALICE);
  }

  /**
   * Insère {@code count} cartes OUVERTES dans une liste : ids, numéros et positions consécutifs ;
   * titre {@code <titlePrefix><n>} ; sans échéance ni description.
   *
   * @param boardId tableau
   * @param listId liste
   * @param firstId id de la première carte
   * @param firstNumber numéro de la première carte
   * @param firstPosition position de la première carte
   * @param count nombre de cartes
   * @param titlePrefix préfixe du titre (suivi de 1..count)
   */
  public static void insertOpenCards(
      int boardId,
      int listId,
      int firstId,
      int firstNumber,
      int firstPosition,
      int count,
      String titlePrefix) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card ("
            + CARD_COLUMNS
            + ") SELECT ? + x.n - 1, CONCAT(?, x.n), NULL, ? + x.n - 1, NULL, 0, NULL, 'none',"
            + " TIMESTAMPADD(SECOND, x.n, '2026-11-20 12:00:00'), ?, 1, ? + x.n - 1, ?, NULL, NULL,"
            + " NULL, NULL FROM "
            + nums(count)
            + " x",
        firstId,
        titlePrefix,
        firstPosition,
        listId,
        firstNumber,
        boardId);
  }

  /**
   * Insère une carte unique (ouverte, archivée ou dans la corbeille).
   *
   * @param boardId tableau
   * @param listId liste
   * @param id id de la carte
   * @param number numéro
   * @param title titre
   * @param description description ou {@code null}
   * @param position position ({@code -1} si archivée ou dans la corbeille)
   * @param archivedAt instant d'archivage ou {@code null}
   * @param deletedAt instant de mise à la corbeille ou {@code null}
   * @param deletedById auteur de la mise à la corbeille ou {@code null}
   */
  public static void insertCard(
      int boardId,
      int listId,
      int id,
      int number,
      String title,
      String description,
      int position,
      String archivedAt,
      String deletedAt,
      Integer deletedById) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card ("
            + CARD_COLUMNS
            + ") VALUES (?, ?, ?, ?, NULL, 0, NULL, 'none', '2026-11-20 12:00:00', ?, 1, ?, ?, NULL,"
            + " ?, ?, ?)",
        id,
        title,
        description,
        position,
        listId,
        number,
        boardId,
        archivedAt,
        deletedAt,
        deletedById);
  }

  /**
   * Aligne {@code card_seq} sur le plus grand numéro du tableau (cohérence V3 après des
   * insertions).
   *
   * @param boardId tableau
   */
  public static void syncCardSeq(int boardId) {
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET card_seq = (SELECT COALESCE(MAX(number), 0) FROM taskora.card WHERE"
            + " board_id = ?) WHERE id = ?",
        boardId,
        boardId);
  }

  // ------------------------------------------------------------------ texte : collation et JSON
  // PHP

  /**
   * Pliage approchant {@code utf8mb4_unicode_ci} pour les données du jeu : sans accent et sans
   * casse (NFD, marques retirées, minuscules). Suffit pour é, à, É… ; ne prétend pas couvrir toute
   * la table UCA (ß, ligatures : absents du jeu).
   *
   * @param s texte
   * @return texte plié
   */
  public static String fold(String s) {
    String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    return d.toLowerCase(Locale.ROOT);
  }

  /**
   * {@code json_encode((string) $v)} de PHP sans option : guillemets, antislash et {@code /}
   * échappés, tout non-ASCII en {@code \\uXXXX} minuscules (paires de substitution comprises).
   *
   * @param v valeur
   * @return texte JSON entre guillemets
   */
  public static String phpJsonString(String v) {
    StringBuilder sb = new StringBuilder("\"");
    for (int i = 0; i < v.length(); i++) {
      char c = v.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '/' -> sb.append("\\/");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        case '\b' -> sb.append("\\b");
        case '\f' -> sb.append("\\f");
        default -> {
          if (c < 0x20 || c > 0x7e) {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    return sb.append('"').toString();
  }

  // ------------------------------------------------------------------ oracle des filtres

  /**
   * Une carte ouverte telle que la base la stocke, avec ses assignés, étiquettes et valeurs de
   * champ (texte JSON brut).
   *
   * @param id identifiant
   * @param number numéro
   * @param title titre
   * @param description description ou {@code null}
   * @param completed achevée
   * @param due échéance (heure murale UTC) ou {@code null}
   * @param assigneeIds identifiants des assignés
   * @param assigneeTexts noms et e-mails des assignés
   * @param labelIds identifiants des étiquettes
   * @param labelNames noms des étiquettes
   * @param rawValues champ → textes JSON stockés
   */
  public record CardRow(
      int id,
      int number,
      String title,
      String description,
      boolean completed,
      LocalDateTime due,
      List<Integer> assigneeIds,
      List<String> assigneeTexts,
      List<Integer> labelIds,
      List<String> labelNames,
      Map<Integer, List<String>> rawValues) {}

  /**
   * Cartes ouvertes d'une liste dans l'ordre (position, id), lues en SQL.
   *
   * @param listId liste
   * @return cartes
   */
  public static List<CardRow> openCards(int listId) {
    String inList =
        "(SELECT id FROM taskora.card WHERE list_id = ? AND archived_at IS NULL AND deleted_at IS"
            + " NULL)";
    Map<Integer, List<Integer>> assigneeIds = new LinkedHashMap<>();
    Map<Integer, List<String>> assigneeTexts = new LinkedHashMap<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT a.card_id, u.id, u.name, u.email FROM taskora.card_assignee a JOIN"
                + " taskora.`user` u ON u.id = a.user_id WHERE a.card_id IN "
                + inList,
            listId)) {
      int card = ((Number) r.get("card_id")).intValue();
      assigneeIds
          .computeIfAbsent(card, k -> new ArrayList<>())
          .add(((Number) r.get("id")).intValue());
      List<String> texts = assigneeTexts.computeIfAbsent(card, k -> new ArrayList<>());
      texts.add((String) r.get("name"));
      texts.add((String) r.get("email"));
    }
    Map<Integer, List<Integer>> labelIds = new LinkedHashMap<>();
    Map<Integer, List<String>> labelNames = new LinkedHashMap<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT cl.card_id, l.id, l.name FROM taskora.card_label cl JOIN taskora.label l ON l.id"
                + " = cl.label_id WHERE cl.card_id IN "
                + inList,
            listId)) {
      int card = ((Number) r.get("card_id")).intValue();
      labelIds.computeIfAbsent(card, k -> new ArrayList<>()).add(((Number) r.get("id")).intValue());
      labelNames.computeIfAbsent(card, k -> new ArrayList<>()).add((String) r.get("name"));
    }
    Map<Integer, Map<Integer, List<String>>> values = new LinkedHashMap<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT card_id, field_id, value FROM taskora.custom_field_value WHERE card_id IN "
                + inList,
            listId)) {
      int card = ((Number) r.get("card_id")).intValue();
      int field = ((Number) r.get("field_id")).intValue();
      values
          .computeIfAbsent(card, k -> new LinkedHashMap<>())
          .computeIfAbsent(field, k -> new ArrayList<>())
          .add((String) r.get("value"));
    }
    List<CardRow> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT id, number, title, description, completed, due_date FROM taskora.card WHERE"
                + " list_id = ? AND archived_at IS NULL AND deleted_at IS NULL ORDER BY position, id",
            listId)) {
      int id = ((Number) r.get("id")).intValue();
      Object completed = r.get("completed");
      boolean done = completed instanceof Boolean b ? b : ((Number) completed).intValue() != 0;
      out.add(
          new CardRow(
              id,
              ((Number) r.get("number")).intValue(),
              (String) r.get("title"),
              (String) r.get("description"),
              done,
              (LocalDateTime) r.get("due_date"),
              assigneeIds.getOrDefault(id, List.of()),
              assigneeTexts.getOrDefault(id, List.of()),
              labelIds.getOrDefault(id, List.of()),
              labelNames.getOrDefault(id, List.of()),
              values.getOrDefault(id, Map.of())));
    }
    return out;
  }

  /**
   * Filtre exprimé en valeurs typées : produit les paramètres de requête ET l'ensemble de cartes
   * attendu (oracle en mémoire, indépendant de {@code CardFilter} et du SQL de board-service).
   */
  public static final class FilterSpec {
    private static final Pattern NUMBER_QUERY = Pattern.compile("^#?(\\d{1,9})$");

    private String q = "";
    private boolean mine;
    private boolean noMember;
    private boolean noLabel;
    private List<Integer> members = List.of();
    private List<Integer> labels = List.of();
    private String status;
    private List<String> due = List.of();
    private final Map<Integer, List<String>> cf = new LinkedHashMap<>();

    /** Mot-clé (déjà trimé, ≤ 100 caractères). */
    public FilterSpec q(String value) {
      this.q = value == null ? "" : value;
      return this;
    }

    /** Cartes assignées à l'appelant. */
    public FilterSpec mine() {
      this.mine = true;
      return this;
    }

    /** Cartes sans assigné. */
    public FilterSpec noMember() {
      this.noMember = true;
      return this;
    }

    /** Cartes d'un des utilisateurs. */
    public FilterSpec members(Integer... ids) {
      this.members = List.of(ids);
      return this;
    }

    /** Cartes sans étiquette. */
    public FilterSpec noLabel() {
      this.noLabel = true;
      return this;
    }

    /** Cartes d'une des étiquettes. */
    public FilterSpec labels(Integer... ids) {
      this.labels = List.of(ids);
      return this;
    }

    /** {@code done} ou {@code open}. */
    public FilterSpec status(String value) {
      this.status = value;
      return this;
    }

    /** Catégories d'échéance parmi none, overdue, day, week, month. */
    public FilterSpec due(String... buckets) {
      this.due = List.of(buckets);
      return this;
    }

    /** Valeurs d'un champ personnalisé (OU entre valeurs, ET entre champs). */
    public FilterSpec cf(int fieldId, String... values) {
      this.cf.put(fieldId, List.of(values));
      return this;
    }

    /** Vrai si aucun filtre n'est actif. */
    public boolean isEmpty() {
      return q.isEmpty()
          && !mine
          && !noMember
          && !noLabel
          && members.isEmpty()
          && labels.isEmpty()
          && status == null
          && due.isEmpty()
          && cf.isEmpty();
    }

    /** Paramètres de requête (ordre stable), valeurs non encodées. */
    public Map<String, String> toParams() {
      Map<String, String> p = new LinkedHashMap<>();
      if (!q.isEmpty()) {
        p.put("q", q);
      }
      if (mine) {
        p.put("mine", "1");
      }
      if (noMember) {
        p.put("noMember", "1");
      }
      if (!members.isEmpty()) {
        p.put("members", join(members));
      }
      if (noLabel) {
        p.put("noLabel", "1");
      }
      if (!labels.isEmpty()) {
        p.put("labels", join(labels));
      }
      if (status != null) {
        p.put("status", status);
      }
      if (!due.isEmpty()) {
        p.put("due", String.join(",", due));
      }
      cf.forEach((field, values) -> p.put("cf[" + field + "]", String.join(",", values)));
      return p;
    }

    private static String join(List<Integer> ids) {
      return String.join(",", ids.stream().map(String::valueOf).toList());
    }

    /**
     * Identifiants attendus, dans l'ordre (position, id) des cartes fournies.
     *
     * @param cards cartes ouvertes de la liste (dans l'ordre de lecture)
     * @param callerId appelant (pour {@code mine})
     * @param now horloge des tests (échéances en UTC)
     * @return ids attendus
     */
    public List<Integer> expectedIds(List<CardRow> cards, int callerId, Instant now) {
      return cards.stream().filter(c -> matches(c, callerId, now)).map(CardRow::id).toList();
    }

    /** Vrai si la carte répond au filtre (OU dans une section, ET entre sections). */
    public boolean matches(CardRow c, int callerId, Instant now) {
      if (!q.isEmpty() && !matchesQ(c)) {
        return false;
      }
      if (mine || noMember || !members.isEmpty()) {
        boolean ok =
            (mine && c.assigneeIds().contains(callerId))
                || (noMember && c.assigneeIds().isEmpty())
                || c.assigneeIds().stream().anyMatch(members::contains);
        if (!ok) {
          return false;
        }
      }
      if (noLabel || !labels.isEmpty()) {
        boolean ok =
            (noLabel && c.labelIds().isEmpty()) || c.labelIds().stream().anyMatch(labels::contains);
        if (!ok) {
          return false;
        }
      }
      if ("done".equals(status) && !c.completed()) {
        return false;
      }
      if ("open".equals(status) && c.completed()) {
        return false;
      }
      if (!due.isEmpty()) {
        Set<String> buckets = T2Fixture.dueBuckets(c.due(), c.completed(), now);
        if (due.stream().noneMatch(buckets::contains)) {
          return false;
        }
      }
      for (Map.Entry<Integer, List<String>> e : cf.entrySet()) {
        Set<String> encoded = new LinkedHashSet<>();
        for (String v : e.getValue()) {
          encoded.add("true".equals(v) ? "true" : phpJsonString(v));
        }
        List<String> stored = c.rawValues().getOrDefault(e.getKey(), List.of());
        if (stored.stream().noneMatch(encoded::contains)) {
          return false;
        }
      }
      return true;
    }

    private boolean matchesQ(CardRow c) {
      String needle = fold(q);
      if (fold(c.title()).contains(needle)) {
        return true;
      }
      if (c.description() != null && fold(c.description()).contains(needle)) {
        return true;
      }
      if (c.labelNames().stream().anyMatch(n -> fold(n).contains(needle))) {
        return true;
      }
      if (c.assigneeTexts().stream().anyMatch(t -> fold(t).contains(needle))) {
        return true;
      }
      // valeur de champ : colonne utf8mb4_bin, comparaison exacte (casse et accents) du texte JSON
      if (c.rawValues().values().stream().flatMap(List::stream).anyMatch(v -> v.contains(q))) {
        return true;
      }
      Matcher m = NUMBER_QUERY.matcher(q);
      return m.matches() && Integer.parseInt(m.group(1)) == c.number();
    }

    @Override
    public String toString() {
      return toParams().toString();
    }
  }

  // ------------------------------------------------------------------ lecture des réponses

  /**
   * Identifiants des éléments d'une page ({@code items[].id}).
   *
   * @param page page JSON
   * @return ids dans l'ordre
   */
  public static List<Integer> itemIds(JsonNode page) {
    List<Integer> ids = new ArrayList<>();
    page.get("items").forEach(i -> ids.add(i.get("id").asInt()));
    return ids;
  }

  /**
   * Noms des champs d'un objet JSON, dans l'ordre d'apparition.
   *
   * @param object objet JSON
   * @return noms
   */
  public static List<String> keys(JsonNode object) {
    List<String> out = new ArrayList<>();
    object.propertyNames().forEach(out::add);
    return out;
  }
}

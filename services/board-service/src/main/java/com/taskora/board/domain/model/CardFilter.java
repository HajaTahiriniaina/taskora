package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Filtres des cartes ouvertes d'une liste ({@code GET /lists/{id}/cards}, {@code GET
 * /boards/{id}/cards}) : analyse et normalisation des paramètres de requête, à l'identique de
 * {@code BoardController::filters} de Symfony (SC-CARD-023 à 025, 040). Java pur : aucune
 * dépendance à Spring ni au SQL ; la traduction en requête (fragments constants, valeurs liées,
 * alias {@code cf0}, {@code cf1}…) est l'affaire de l'adapter de persistance.
 *
 * <p>Tests de référence : {@code CardFilterSpecTest} (unitaire) et {@code CardFilterIT}.
 *
 * <p>Sémantique (contrat, paramètres {@code Filter*}) : OU à l'intérieur d'une section (assignés :
 * {@code mine}, {@code noMember}, {@code members} ; étiquettes : {@code noLabel}, {@code labels} ;
 * échéances : {@code due}), ET entre sections ({@code q}, assignés, étiquettes, {@code status},
 * échéances, chaque champ de {@code cf}).
 *
 * @param q mot-clé : trim PHP puis 100 premiers points de code ; chaîne vide si absent
 * @param mine vrai si {@code mine} est un booléen vrai (cartes assignées à l'appelant ;
 *     l'identifiant de l'appelant est fourni à la requête, pas ici)
 * @param noMember vrai si {@code noMember} est un booléen vrai (cartes sans assigné)
 * @param members identifiants d'utilisateurs : {@code intval} de chaque élément, zéros retirés (les
 *     doublons et les négatifs restent), 100 premiers au plus
 * @param noLabel vrai si {@code noLabel} est un booléen vrai (cartes sans étiquette)
 * @param labels identifiants d'étiquettes : mêmes règles que {@code members}
 * @param status {@link Status#DONE} ou {@link Status#OPEN} (valeurs exactes, sensibles à la casse),
 *     {@code null} sinon
 * @param due catégories d'échéance retenues parmi {@link Due} (valeurs exactes, sensibles à la
 *     casse ; les autres sont ignorées) ; liste vide si aucune
 * @param customFields champs personnalisés : identifiant de champ (conversion {@code intval}, ≤ 0
 *     ignoré) → valeurs brutes (valeurs vides retirées, {@code "0"} conservé, 50 premières au plus)
 *     ; un champ sans valeur est absent ; deux clés de même entier : la dernière l'emporte
 */
public record CardFilter(
    String q,
    boolean mine,
    boolean noMember,
    List<Long> members,
    boolean noLabel,
    List<Long> labels,
    @Nullable Status status,
    List<Due> due,
    Map<Long, List<String>> customFields) {

  /** Longueur maximale de {@code q}, en points de code. */
  public static final int MAX_Q_LENGTH = 100;

  /** Nombre maximal d'identifiants retenus pour {@code members} et {@code labels}. */
  public static final int MAX_IDS = 100;

  /** Nombre maximal de valeurs retenues par champ personnalisé. */
  public static final int MAX_CUSTOM_VALUES = 50;

  /** Valeurs acceptées de {@code status}. */
  public enum Status {
    /** Cartes achevées ({@code status=done}). */
    DONE,
    /** Cartes non achevées ({@code status=open}). */
    OPEN
  }

  /** Valeurs acceptées de {@code due} ({@code none,overdue,day,week,month}). */
  public enum Due {
    /** Sans échéance. */
    NONE,
    /** Échéance passée et carte non achevée. */
    OVERDUE,
    /** Maintenant ≤ échéance &lt; maintenant + 1 jour (UTC). */
    DAY,
    /** Maintenant ≤ échéance &lt; maintenant + 7 jours (UTC). */
    WEEK,
    /** Maintenant ≤ échéance &lt; maintenant + 30 jours (UTC). */
    MONTH
  }

  /**
   * Filtre vide (aucune restriction) : {@code q} vide, aucun booléen, aucune liste, aucun statut.
   *
   * @return filtre vide
   */
  public static CardFilter none() {
    return new CardFilter("", false, false, List.of(), false, List.of(), null, List.of(), Map.of());
  }

  /**
   * Analyse les paramètres bruts de la requête. Chaque nom est tel qu'envoyé ({@code q}, {@code
   * mine}, {@code cf[12]}, {@code members[]}…) ; une valeur répétée ({@code q=a&q=b}) : la dernière
   * l'emporte (comme {@code parse_str}). Les paramètres étrangers ({@code offset}, {@code limit},
   * {@code lists}…) sont ignorés.
   *
   * <p>Règles : {@code q} = trim PHP puis 100 points de code ; booléens ({@code mine}, {@code
   * noMember}, {@code noLabel}) = {@link #toBoolean(String, String)} ; {@code members} et {@code
   * labels} = {@link #intList(String)} limitée à 100 ; {@code status} hors {@code done}/{@code
   * open} → {@code null} ; {@code due} = éléments de la liste séparée par virgules appartenant à
   * {@link Due} ; {@code cf[<clé>]=v1,v2} → clé {@code intval} &gt; 0, valeurs non vides (le texte
   * tel quel, sans trim), 50 au plus, champ sans valeur ignoré.
   *
   * @param rawParameters paramètres de requête par nom brut (liste vide ou absente = paramètre
   *     absent)
   * @return filtre normalisé
   * @throws com.taskora.board.domain.exception.ValidationException (QueryInvalid) avec le message
   *     exact de Symfony 8.1 si {@code q}, {@code members}, {@code labels}, {@code status} ou
   *     {@code due} est envoyé en tableau, si {@code mine}, {@code noMember} ou {@code noLabel} est
   *     un tableau ou n'est pas un booléen, ou si {@code cf} est envoyé sans crochets ; jamais
   *     d'autre exception
   */
  public static CardFilter parse(Map<String, List<String>> rawParameters) {
    // ordre d'évaluation de BoardController::filters : due, status, cf, puis le tableau littéral
    List<Due> due = due(scalar(rawParameters, "due"));
    Status status = status(scalar(rawParameters, "status"));
    if (rawParameters.containsKey("cf")) {
      throw new ValidationException(DomainMessages.QUERY_CF_NOT_ARRAY);
    }
    Map<Long, List<String>> customFields = customFields(rawParameters);
    String q = normalizeQ(scalar(rawParameters, "q"));
    boolean mine = bool(rawParameters, "mine");
    boolean noMember = bool(rawParameters, "noMember");
    List<Long> members = cap(intList(scalar(rawParameters, "members")), MAX_IDS);
    boolean noLabel = bool(rawParameters, "noLabel");
    List<Long> labels = cap(intList(scalar(rawParameters, "labels")), MAX_IDS);
    return new CardFilter(q, mine, noMember, members, noLabel, labels, status, due, customFields);
  }

  /**
   * Règle du mot-clé {@code q}, partagée avec {@link ArchiveSearch} : trim PHP puis {@link
   * #MAX_Q_LENGTH} premiers points de code.
   */
  static String normalizeQ(String raw) {
    return PhpString.truncate(PhpString.trim(raw), MAX_Q_LENGTH);
  }

  /**
   * {@code intval} de PHP sur une chaîne : préfixe numérique (espaces de tête admis, signe,
   * notation décimale ou exponentielle), 0 sinon ; la partie fractionnaire est tronquée ; saturé à
   * {@link Long#MAX_VALUE} / {@link Long#MIN_VALUE}.
   *
   * @param raw chaîne brute
   * @return entier PHP
   */
  public static long intval(String raw) {
    return PhpValues.toInt(raw);
  }

  /**
   * {@code array_values(array_filter(array_map('intval', explode(',', $raw))))} : chaque élément
   * converti par {@link #intval(String)}, zéros retirés, ordre et doublons conservés, sans limite
   * de taille (l'appelant tronque : 100 pour {@code members} et {@code labels}, 20 listes pour le
   * chargement groupé).
   *
   * @param raw liste séparée par des virgules, peut être vide
   * @return entiers non nuls
   */
  public static List<Long> intList(String raw) {
    List<Long> out = new ArrayList<>();
    for (String part : raw.split(",", -1)) {
      long value = intval(part);
      if (value != 0L) {
        out.add(value);
      }
    }
    return List.copyOf(out);
  }

  /**
   * {@code InputBag::getBoolean} de Symfony ({@code filter_var(…, FILTER_VALIDATE_BOOL,
   * FILTER_NULL_ON_FAILURE)}) : {@code 1}, {@code true}, {@code on}, {@code yes} (sans distinction
   * de casse, espaces autour ignorés) → vrai ; {@code 0}, {@code false}, {@code off}, {@code no} et
   * la chaîne vide → faux ; toute autre valeur est refusée.
   *
   * @param name nom du paramètre (pour le message)
   * @param raw valeur brute
   * @return booléen PHP
   * @throws ValidationException message de Symfony si la valeur n'est pas un booléen
   */
  public static boolean toBoolean(String name, String raw) {
    int start = 0;
    int end = raw.length();
    while (start < end && isFilterSpace(raw.charAt(start))) {
      start++;
    }
    while (end > start && isFilterSpace(raw.charAt(end - 1))) {
      end--;
    }
    String word = raw.substring(start, end);
    if ("1".equals(word)
        || "true".equalsIgnoreCase(word)
        || "on".equalsIgnoreCase(word)
        || "yes".equalsIgnoreCase(word)) {
      return true;
    }
    if (word.isEmpty()
        || "0".equals(word)
        || "false".equalsIgnoreCase(word)
        || "off".equalsIgnoreCase(word)
        || "no".equalsIgnoreCase(word)) {
      return false;
    }
    throw new ValidationException(DomainMessages.queryNotBool(name));
  }

  /**
   * Motif {@code LIKE} de la recherche : {@code '%' + addcslashes(q, '%_') + '%'}, soit un
   * antislash devant chaque {@code %} et chaque {@code _} et rien d'autre (l'antislash lui-même
   * n'est pas protégé, comme Symfony).
   *
   * @param q mot-clé déjà normalisé
   * @return motif lié en paramètre
   */
  public static String likePattern(String q) {
    StringBuilder out = new StringBuilder(q.length() + 2).append('%');
    for (int i = 0; i < q.length(); i++) {
      char c = q.charAt(i);
      if (c == '%' || c == '_') {
        out.append('\\');
      }
      out.append(c);
    }
    return out.append('%').toString();
  }

  /**
   * Numéro de carte visé par {@code q} : {@code q} vaut {@code #N} ou {@code N} avec 1 à 9 chiffres
   * ASCII (expression {@code ^#?(\d{1,9})$}).
   *
   * @return le numéro, vide si {@code q} n'a pas cette forme
   */
  public OptionalInt numberQuery() {
    Matcher m = NUMBER_QUERY.matcher(q);
    if (!m.matches()) {
      return OptionalInt.empty();
    }
    return OptionalInt.of(Integer.parseInt(group(m)));
  }

  /**
   * Vrai si aucun filtre n'est actif (équivalent de {@code !hasFilters} de Symfony : {@code q}
   * vide, aucun booléen, aucune liste, ni statut, ni échéance, ni champ).
   *
   * @return vrai si le filtre est vide
   */
  public boolean isEmpty() {
    return q.isEmpty()
        && !mine
        && !noMember
        && members.isEmpty()
        && !noLabel
        && labels.isEmpty()
        && status == null
        && due.isEmpty()
        && customFields.isEmpty();
  }

  /** {@code ^#?(\d{1,9})$} (chiffres ASCII seulement). */
  private static final Pattern NUMBER_QUERY = Pattern.compile("#?([0-9]{1,9})");

  /** Préfixe des champs personnalisés. */
  private static final String CF_PREFIX = "cf[";

  /**
   * Profondeur maximale de PHP ({@code max_input_nesting_level} = 64) : {@code cf[<id>]} suivi de
   * 63 paires de crochets au plus ; au-delà la variable est ignorée.
   */
  private static final int MAX_NESTED_PAIRS = 63;

  /** Conversion {@code (string)} d'un tableau en PHP. */
  private static final String PHP_ARRAY = "Array";

  private static boolean isFilterSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0x0B || c == '\f';
  }

  private static boolean isArray(Map<String, List<String>> parameters, String name) {
    for (String key : parameters.keySet()) {
      if (key.startsWith(name + "[")) {
        return true;
      }
    }
    return false;
  }

  /** {@code InputBag::get} : dernière valeur, chaîne vide si absent ; un tableau est refusé. */
  private static String scalar(Map<String, List<String>> parameters, String name) {
    if (isArray(parameters, name)) {
      throw new ValidationException(DomainMessages.queryNonScalar(name));
    }
    List<String> values = parameters.get(name);
    return values == null || values.isEmpty() ? "" : values.getLast();
  }

  /** {@code InputBag::getBoolean} : faux si absent ; un tableau ou un non-booléen est refusé. */
  private static boolean bool(Map<String, List<String>> parameters, String name) {
    if (isArray(parameters, name)) {
      throw new ValidationException(DomainMessages.queryArrayGiven(name));
    }
    List<String> values = parameters.get(name);
    return values != null && !values.isEmpty() && toBoolean(name, values.getLast());
  }

  private static <T> List<T> cap(List<T> values, int max) {
    return values.size() <= max ? values : List.copyOf(values.subList(0, max));
  }

  private static @Nullable Status status(String raw) {
    return switch (raw) {
      case "done" -> Status.DONE;
      case "open" -> Status.OPEN;
      default -> null;
    };
  }

  private static List<Due> due(String raw) {
    Set<Due> out = new LinkedHashSet<>();
    for (String part : raw.split(",", -1)) {
      switch (part) {
        case "none" -> out.add(Due.NONE);
        case "overdue" -> out.add(Due.OVERDUE);
        case "day" -> out.add(Due.DAY);
        case "week" -> out.add(Due.WEEK);
        case "month" -> out.add(Due.MONTH);
        default -> {
          // valeur hors liste : ignorée
        }
      }
    }
    return List.copyOf(out);
  }

  private static Map<Long, List<String>> customFields(Map<String, List<String>> parameters) {
    Map<Long, List<String>> out = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> entry : parameters.entrySet()) {
      String name = entry.getKey();
      int pairs = nestedPairs(name);
      if (pairs < 0 || pairs > MAX_NESTED_PAIRS || entry.getValue().isEmpty()) {
        continue;
      }
      long field = intval(name.substring(CF_PREFIX.length(), name.indexOf(']')));
      // cf[<id>][…] : le tableau imbriqué devient la chaîne « Array » (BoardController::filters)
      String last = pairs == 0 ? entry.getValue().getLast() : PHP_ARRAY;
      List<String> values = new ArrayList<>();
      for (String value : last.split(",", -1)) {
        if (!value.isEmpty()) {
          values.add(value);
        }
      }
      if (field > 0 && !values.isEmpty()) {
        out.put(field, List.copyOf(cap(values, MAX_CUSTOM_VALUES)));
      }
    }
    return Collections.unmodifiableMap(out);
  }

  /**
   * Nombre de paires de crochets qui suivent {@code cf[<clé>]} (analyse itérative, sans expression
   * régulière) ; {@code -1} si le nom n'a pas la forme {@code cf[<clé>]([<texte>])*} où ni la clé
   * ni le texte ne contiennent de crochet.
   */
  private static int nestedPairs(String name) {
    if (!name.startsWith(CF_PREFIX)) {
      return -1;
    }
    int close = name.indexOf(']', CF_PREFIX.length());
    if (close < 0 || hasOpenBetween(name, CF_PREFIX.length(), close)) {
      return -1;
    }
    int pairs = 0;
    int i = close + 1;
    while (i < name.length()) {
      if (name.charAt(i) != '[') {
        return -1;
      }
      int end = name.indexOf(']', i + 1);
      if (end < 0 || hasOpenBetween(name, i + 1, end)) {
        return -1;
      }
      pairs++;
      if (pairs > MAX_NESTED_PAIRS) {
        return pairs; // trop profond : ignoré par PHP, inutile d'analyser la suite
      }
      i = end + 1;
    }
    return pairs;
  }

  private static boolean hasOpenBetween(String name, int from, int limit) {
    int open = name.indexOf('[', from);
    return open >= 0 && open < limit;
  }

  /** Premier groupe d'une expression qui l'a nécessairement capturé. */
  private static String group(Matcher matcher) {
    String group = matcher.group(1);
    if (group == null) {
      throw new IllegalStateException("groupe non capturé");
    }
    return group;
  }
}

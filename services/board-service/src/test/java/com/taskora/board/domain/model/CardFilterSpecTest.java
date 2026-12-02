package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.CardFilter.Due;
import com.taskora.board.domain.model.CardFilter.Status;
import com.taskora.board.support.SymfonyQueryErrors;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-CARD-023, 024, 025, 040 (unitaire) — analyse des paramètres de filtre, sans base ni HTTP. Les
 * valeurs attendues sont celles de PHP 8 (golden relevé avec {@code intval}, {@code filter_var(…,
 * FILTER_VALIDATE_BOOL)}, {@code addcslashes}, {@code array_filter}) et de {@code
 * BoardController::filters}.
 */
class CardFilterSpecTest {
  /** Paramètres dans l'ordre de la requête : {@code params("q", "a", "cf[1]", "x,y")}. */
  private static Map<String, List<String>> params(String... pairs) {
    Map<String, List<String>> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.computeIfAbsent(pairs[i], k -> new ArrayList<>()).add(pairs[i + 1]);
    }
    return m;
  }

  private static CardFilter parse(String... pairs) {
    return CardFilter.parse(params(pairs));
  }

  // ------------------------------------------------------------------ filtre vide

  @Test
  @DisplayName("SC-CARD-023 — aucun paramètre : filtre vide (q vide, rien d'actif)")
  void emptyFilter() {
    CardFilter f = CardFilter.parse(Map.of());
    assertThat(f.q()).isEmpty();
    assertThat(f.mine()).isFalse();
    assertThat(f.noMember()).isFalse();
    assertThat(f.members()).isEmpty();
    assertThat(f.noLabel()).isFalse();
    assertThat(f.labels()).isEmpty();
    assertThat(f.status()).isNull();
    assertThat(f.due()).isEmpty();
    assertThat(f.customFields()).isEmpty();
    assertThat(f.isEmpty()).isTrue();
    assertThat(CardFilter.none()).isEqualTo(f);
  }

  @Test
  @DisplayName("SC-CARD-023 — les paramètres étrangers (offset, limit, lists) sont ignorés")
  void foreignParametersIgnored() {
    CardFilter f = parse("offset", "30", "limit", "10", "lists", "1,2", "zzz", "1");
    assertThat(f).isEqualTo(CardFilter.none());
    assertThat(f.isEmpty()).isTrue();
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("activeFilters")
  @DisplayName("SC-CARD-024 — isEmpty est faux dès qu'un filtre est actif")
  void notEmptyWhenAnyActive(String label, Map<String, List<String>> p) {
    assertThat(CardFilter.parse(p).isEmpty()).as(label).isFalse();
  }

  static Stream<Arguments> activeFilters() {
    return Stream.of(
        Arguments.of("q", params("q", "a")),
        Arguments.of("mine", params("mine", "1")),
        Arguments.of("noMember", params("noMember", "true")),
        Arguments.of("members", params("members", "3")),
        Arguments.of("noLabel", params("noLabel", "on")),
        Arguments.of("labels", params("labels", "3")),
        Arguments.of("status", params("status", "done")),
        Arguments.of("due", params("due", "none")),
        Arguments.of("cf", params("cf[1]", "a")));
  }

  // ------------------------------------------------------------------ q

  @ParameterizedTest(name = "[{index}] {0} -> {1}")
  @MethodSource("qTable")
  @DisplayName("SC-CARD-023 — q : trim PHP puis 100 premiers points de code")
  void qNormalisation(String raw, String expected) {
    assertThat(parse("q", raw).q()).isEqualTo(expected);
  }

  static Stream<Arguments> qTable() {
    return Stream.of(
        Arguments.of("paiement", "paiement"),
        Arguments.of("  paiement \t\n", "paiement"),
        Arguments.of("\u0000\u000Bx\r", "x"),
        Arguments.of("   ", ""),
        Arguments.of("", ""),
        // l'espace insécable n'est pas dans la liste de trim de PHP
        Arguments.of(" x ", " x "),
        Arguments.of("a".repeat(300), "a".repeat(100)),
        Arguments.of("a".repeat(100), "a".repeat(100)),
        Arguments.of("a".repeat(99) + "é" + "zzz", "a".repeat(99) + "é"),
        // le trim précède la troncature : 5 espaces + 100 'a' + 'b' -> 100 'a'
        Arguments.of("     " + "a".repeat(100) + "b", "a".repeat(100)),
        // points de code, pas unités UTF-16 : 100 émojis conservés, le 101e coupé
        Arguments.of("😀".repeat(101), "😀".repeat(100)),
        Arguments.of("%_\\", "%_\\"));
  }

  @Test
  @DisplayName("SC-CARD-023 — q répété (q=a&q=b) : la dernière valeur l'emporte")
  void lastQWins() {
    assertThat(parse("q", "a", "q", "b").q()).isEqualTo("b");
  }

  @ParameterizedTest(name = "[{index}] {0} -> {1}")
  @MethodSource("numberQueries")
  @DisplayName("SC-CARD-023 — numéro visé par q : #N ou N, 1 à 9 chiffres ASCII")
  void numberQuery(String q, Integer expected) {
    var number = parse("q", q).numberQuery();
    if (expected == null) {
      assertThat(number).isEmpty();
    } else {
      assertThat(number).hasValue(expected);
    }
  }

  static Stream<Arguments> numberQueries() {
    return Stream.of(
        Arguments.of("#12", 12),
        Arguments.of("12", 12),
        Arguments.of("012", 12),
        Arguments.of("#0", 0),
        Arguments.of("123456789", 123456789),
        Arguments.of("  #7 ", 7),
        Arguments.of("1234567890", null),
        Arguments.of("#", null),
        Arguments.of("##12", null),
        Arguments.of("#12a", null),
        Arguments.of("12 13", null),
        Arguments.of("-12", null),
        Arguments.of("paiement", null),
        Arguments.of("", null),
        // chiffres arabes-indiques : \d de PCRE sans /u ne reconnaît que 0-9
        Arguments.of("١٢", null));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("likePatterns")
  @DisplayName("SC-CARD-023 — motif LIKE : % et _ échappés par un antislash, rien d'autre")
  void likePattern(String q, String expected) {
    assertThat(CardFilter.likePattern(q)).isEqualTo(expected);
  }

  static Stream<Arguments> likePatterns() {
    return Stream.of(
        Arguments.of("paiement", "%paiement%"),
        Arguments.of("50%", "%50\\%%"),
        Arguments.of("a_b", "%a\\_b%"),
        Arguments.of("%", "%\\%%"),
        Arguments.of("_", "%\\_%"),
        Arguments.of("%_%_", "%\\%\\_\\%\\_%"),
        // comme addcslashes($q, '%_') : l'antislash et les apostrophes ne sont pas touchés
        Arguments.of("a\\b", "%a\\b%"),
        Arguments.of("l'école", "%l'école%"),
        Arguments.of("", "%%"));
  }

  // ------------------------------------------------------------------ booléens

  @ParameterizedTest(name = "[{index}] \"{0}\" -> vrai")
  @ValueSource(
      strings = {"1", "true", "TRUE", "True", "on", "On", "ON", "yes", "YES", " 1 ", "\t1", "yes "})
  @DisplayName(
      "SC-CARD-024 — booléens de getBoolean vrais : 1, true, on, yes (casse et espaces libres)")
  void booleansTrue(String raw) {
    CardFilter f = parse("mine", raw, "noMember", raw, "noLabel", raw);
    assertThat(f.mine()).isTrue();
    assertThat(f.noMember()).isTrue();
    assertThat(f.noLabel()).isTrue();
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> faux")
  @ValueSource(strings = {"0", "false", "FALSE", "off", "OFF", "no", "No", "", " "})
  @DisplayName(
      "SC-CARD-024 — booléens de getBoolean faux : 0, false, off, no, vide (casse et espaces libres)")
  void booleansFalse(String raw) {
    CardFilter f = parse("mine", raw, "noMember", raw, "noLabel", raw);
    assertThat(f.mine()).isFalse();
    assertThat(f.noMember()).isFalse();
    assertThat(f.noLabel()).isFalse();
    assertThat(f.isEmpty()).isTrue();
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> 400 comme Symfony")
  @ValueSource(
      strings = {
        "2", "abc", "y", "t", "n", "N", "truee", "-1", "yes!", "+1", "1.0", "1.5", "null", "NULL"
      })
  @DisplayName(
      "SC-CARD-040 — mine, noMember, noLabel non booléens (FILTER_VALIDATE_BOOL) : message exact de Symfony 8.1 (revue T2 B2)")
  void booleansInvalid(String raw) {
    for (String name : List.of("mine", "noMember", "noLabel")) {
      assertThatThrownBy(() -> parse(name, raw))
          .as("%s=%s", name, raw)
          .isInstanceOf(ValidationException.class)
          .hasMessage(SymfonyQueryErrors.notBool(name));
    }
  }

  // ------------------------------------------------------------------ intval

  @ParameterizedTest(name = "[{index}] intval(\"{0}\") = {1}")
  @MethodSource("intvalGolden")
  @DisplayName("SC-CARD-025 — intval de PHP : préfixe numérique, sinon 0")
  void intval(String raw, long expected) {
    assertThat(CardFilter.intval(raw)).isEqualTo(expected);
  }

  static Stream<Arguments> intvalGolden() {
    return Stream.of(
        Arguments.of("12", 12L),
        Arguments.of("012", 12L),
        Arguments.of("-3", -3L),
        Arguments.of("+4", 4L),
        Arguments.of(" 5", 5L),
        Arguments.of("5 ", 5L),
        Arguments.of("\t9", 9L),
        Arguments.of("7abc", 7L),
        Arguments.of("1abc", 1L),
        Arguments.of("abc", 0L),
        Arguments.of("", 0L),
        Arguments.of("  ", 0L),
        Arguments.of("-0", 0L),
        Arguments.of("1.9", 1L),
        Arguments.of(".5", 0L),
        Arguments.of("1e3", 1000L),
        Arguments.of("0x1A", 0L),
        Arguments.of("1_000", 1L),
        Arguments.of("1 2", 1L),
        Arguments.of("99999999999999999999", Long.MAX_VALUE));
  }

  @Test
  @DisplayName(
      "SC-CARD-025 — intList : zéros retirés, ordre et doublons conservés, négatifs gardés")
  void intList() {
    assertThat(CardFilter.intList("1,01,0,abc,-3,7abc,,  8 ,0x5"))
        .containsExactly(1L, 1L, -3L, 7L, 8L);
    assertThat(CardFilter.intList("")).isEmpty();
    assertThat(CardFilter.intList(",,,")).isEmpty();
    assertThat(CardFilter.intList("5")).containsExactly(5L);
  }

  // ------------------------------------------------------------------ members et labels

  @Test
  @DisplayName("SC-CARD-024 — members et labels : intval, zéros retirés, doublons conservés")
  void membersAndLabels() {
    CardFilter f = parse("members", "1,01,0,abc,-3,7abc", "labels", "2401, 2402 ,x");
    assertThat(f.members()).containsExactly(1L, 1L, -3L, 7L);
    assertThat(f.labels()).containsExactly(2401L, 2402L);
  }

  @Test
  @DisplayName("SC-CARD-023 — injection dans members ou labels : seul le préfixe entier est retenu")
  void idListsDropInjection() {
    assertThat(parse("members", "1 OR 1=1").members()).containsExactly(1L);
    assertThat(parse("members", "1);DROP TABLE card;--").members()).containsExactly(1L);
    assertThat(parse("labels", "2401) OR (1=1").labels()).containsExactly(2401L);
    assertThat(parse("labels", "' OR '1'='1").labels()).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-025 — members : 100 éléments au plus, zéros retirés avant la troncature")
  void membersCappedAt100() {
    String raw =
        "0,0,0,"
            + String.join(",", IntStream.rangeClosed(1, 150).mapToObj(Integer::toString).toList());
    List<Long> members = parse("members", raw).members();
    assertThat(members).hasSize(100);
    assertThat(members.getFirst()).isEqualTo(1L);
    assertThat(members.getLast()).isEqualTo(100L);
    assertThat(parse("labels", raw).labels()).hasSize(100).last().isEqualTo(100L);
    assertThat(parse("members", raw.replace("0,0,0,", "")).members()).hasSize(100);
  }

  @Test
  @DisplayName("SC-CARD-025 — exactement 100 éléments : tous conservés")
  void membersExactly100() {
    String raw =
        String.join(",", IntStream.rangeClosed(1, 100).mapToObj(Integer::toString).toList());
    assertThat(parse("members", raw).members()).hasSize(100);
  }

  // ------------------------------------------------------------------ status et due

  @ParameterizedTest(name = "[{index}] status={0} -> {1}")
  @MethodSource("statusTable")
  @DisplayName("SC-CARD-024 — status : done ou open exactement, toute autre valeur ignorée")
  void status(String raw, Status expected) {
    assertThat(parse("status", raw).status()).isEqualTo(expected);
  }

  static Stream<Arguments> statusTable() {
    return Stream.of(
        Arguments.of("done", Status.DONE),
        Arguments.of("open", Status.OPEN),
        Arguments.of("DONE", null),
        Arguments.of("Open", null),
        Arguments.of(" done", null),
        Arguments.of("closed", null),
        Arguments.of("", null),
        Arguments.of("done,open", null));
  }

  @ParameterizedTest(name = "[{index}] due={0}")
  @MethodSource("dueTable")
  @DisplayName(
      "SC-CARD-024 — due : seules none, overdue, day, week, month sont retenues (casse exacte)")
  void due(String raw, List<Due> expected) {
    // array_intersect conserve l'ordre et les doublons de l'entrée : seul l'ensemble compte
    assertThat(new LinkedHashSet<>(parse("due", raw).due()))
        .containsExactlyInAnyOrderElementsOf(expected);
  }

  static Stream<Arguments> dueTable() {
    return Stream.of(
        Arguments.of(
            "none,overdue,day,week,month",
            List.of(Due.NONE, Due.OVERDUE, Due.DAY, Due.WEEK, Due.MONTH)),
        Arguments.of("overdue,day", List.of(Due.OVERDUE, Due.DAY)),
        Arguments.of("day", List.of(Due.DAY)),
        Arguments.of("day,day,week", List.of(Due.DAY, Due.WEEK)),
        Arguments.of("year,day,tomorrow", List.of(Due.DAY)),
        Arguments.of("Day,WEEK,Month", List.of()),
        Arguments.of(" day,week ", List.of()),
        Arguments.of("day, week", List.of(Due.DAY)),
        Arguments.of("", List.of()),
        Arguments.of(",,", List.of()),
        Arguments.of("year", List.of()),
        Arguments.of("day;week", List.of()),
        Arguments.of("1=1", List.of()));
  }

  // ------------------------------------------------------------------ cf

  @Test
  @DisplayName("SC-CARD-025 — cf[id]=v1,v2 : clé entière, valeurs séparées par des virgules")
  void customFieldsNominal() {
    CardFilter f = parse("cf[2301]", "acme,globex", "cf[2302]", "true");
    assertThat(f.customFields())
        .containsOnlyKeys(2301L, 2302L)
        .containsEntry(2301L, List.of("acme", "globex"))
        .containsEntry(2302L, List.of("true"));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"cf[0]", "cf[abc]", "cf[-1]", "cf[]", "cf[ ]", "cf[.5]", "cf[x1]"})
  @DisplayName("SC-CARD-025 — clé ≤ 0 ou non numérique : champ ignoré")
  void customFieldIgnoredKeys(String key) {
    assertThat(parse(key, "a,b").customFields()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-025 — clés converties par intval : cf[1abc] -> 1, cf[ 2] -> 2, cf[007] -> 7")
  void customFieldIntvalKeys() {
    assertThat(parse("cf[1abc]", "a").customFields()).containsOnlyKeys(1L);
    assertThat(parse("cf[ 2]", "a").customFields()).containsOnlyKeys(2L);
    assertThat(parse("cf[007]", "a").customFields()).containsOnlyKeys(7L);
    assertThat(parse("cf[1e1]", "a").customFields()).containsOnlyKeys(10L);
  }

  @Test
  @DisplayName("SC-CARD-025 — deux clés de même entier : la dernière l'emporte (cf[1] puis cf[01])")
  void customFieldSameIntegerLastWins() {
    assertThat(parse("cf[1]", "a", "cf[01]", "b").customFields())
        .containsExactly(Map.entry(1L, List.of("b")));
  }

  @Test
  @DisplayName("SC-CARD-025 — valeurs vides retirées, \"0\" conservé, aucun trim des valeurs")
  void customFieldValues() {
    assertThat(parse("cf[1]", ",a,,b,").customFields()).containsEntry(1L, List.of("a", "b"));
    assertThat(parse("cf[1]", "0").customFields()).containsEntry(1L, List.of("0"));
    assertThat(parse("cf[1]", " a, b ").customFields()).containsEntry(1L, List.of(" a", " b "));
  }

  @ParameterizedTest(name = "[{index}] cf[1]=\"{0}\"")
  @ValueSource(strings = {"", ",", ",,,"})
  @DisplayName("SC-CARD-025 — un champ sans aucune valeur est ignoré")
  void customFieldWithoutValuesIgnored(String raw) {
    assertThat(parse("cf[1]", raw).customFields()).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-025 — plus de 50 valeurs : les 50 premières, vides retirées avant la coupe")
  void customFieldValuesCappedAt50() {
    List<String> values = IntStream.rangeClosed(1, 80).mapToObj(i -> "v" + i).toList();
    String raw = ",," + String.join(",,", values);
    List<String> kept = parse("cf[1]", raw).customFields().get(1L);
    assertThat(kept).hasSize(50);
    assertThat(kept.getFirst()).isEqualTo("v1");
    assertThat(kept.getLast()).isEqualTo("v50");
    assertThat(parse("cf[1]", String.join(",", values.subList(0, 50))).customFields().get(1L))
        .hasSize(50);
  }

  @Test
  @DisplayName("SC-CARD-025 — un champ valide et un champ ignoré : seul le valide reste")
  void customFieldMixed() {
    assertThat(parse("cf[2301]", "acme", "cf[0]", "zzz", "cf[abc]", "zzz").customFields())
        .containsOnlyKeys(2301L);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — valeur de cf avec guillemets, antislash, SQL : conservée telle quelle (la liaison fait le reste)")
  void customFieldValuesKeptVerbatim() {
    assertThat(parse("cf[1]", "x') OR ('1'='1").customFields().get(1L))
        .containsExactly("x') OR ('1'='1");
  }

  // ------------------------------------------------------------------ paramètres mal formés

  @ParameterizedTest(name = "[{index}] {0} -> {1}")
  @MethodSource("arraysForScalars")
  @DisplayName(
      "SC-CARD-040 — paramètre scalaire envoyé en tableau : message exact de Symfony 8.1 (get : non-scalar ; getBoolean : array)")
  void arrayForScalarIsInvalid(String name, String message) {
    assertThatThrownBy(() -> parse(name, "x"))
        .isInstanceOf(ValidationException.class)
        .hasMessage(message);
  }

  static Stream<Arguments> arraysForScalars() {
    return Stream.of(
        Arguments.of("q[]", SymfonyQueryErrors.nonScalar("q")),
        Arguments.of("q[a]", SymfonyQueryErrors.nonScalar("q")),
        Arguments.of("mine[]", SymfonyQueryErrors.arrayGiven("mine")),
        Arguments.of("noMember[]", SymfonyQueryErrors.arrayGiven("noMember")),
        Arguments.of("members[]", SymfonyQueryErrors.nonScalar("members")),
        Arguments.of("members[0]", SymfonyQueryErrors.nonScalar("members")),
        Arguments.of("noLabel[]", SymfonyQueryErrors.arrayGiven("noLabel")),
        Arguments.of("labels[]", SymfonyQueryErrors.nonScalar("labels")),
        Arguments.of("status[]", SymfonyQueryErrors.nonScalar("status")),
        Arguments.of("due[]", SymfonyQueryErrors.nonScalar("due")));
  }

  @ParameterizedTest(name = "[{index}] cf=\"{0}\"")
  @ValueSource(strings = {"x", "abc", ""})
  @DisplayName(
      "SC-CARD-040 — cf sans crochets (cf=x, cf=) : message exact de Symfony 8.1 (ParameterBag::all)")
  void cfWithoutBracketsIsInvalid(String raw) {
    assertThatThrownBy(() -> parse("cf", raw))
        .isInstanceOf(ValidationException.class)
        .hasMessage(SymfonyQueryErrors.CF_NOT_ARRAY);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — le tableau n'est invalide que pour le paramètre concerné : lists[] ou foo[] sont ignorés")
  void foreignArraysIgnored() {
    assertThatCode(() -> parse("foo[]", "1", "lists[]", "2")).doesNotThrowAnyException();
    assertThat(parse("foo[]", "1")).isEqualTo(CardFilter.none());
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — un tableau malformé est refusé même si les autres paramètres sont valides")
  void invalidWinsOverValid() {
    assertThatThrownBy(() -> parse("q", "ok", "labels", "1,2", "status[]", "done"))
        .isInstanceOf(ValidationException.class)
        .hasMessage(SymfonyQueryErrors.nonScalar("status"));
  }

  // ------------------------------------------------------------------ combinaison

  @Test
  @DisplayName(
      "SC-CARD-024 — mine=1&noMember=1&labels=3&status=open&due=overdue,day : toutes les sections lues")
  void fullCombination() {
    CardFilter f =
        parse(
            "q",
            " retard ",
            "mine",
            "1",
            "noMember",
            "1",
            "labels",
            "3",
            "status",
            "open",
            "due",
            "overdue,day",
            "cf[2301]",
            "acme,globex",
            "cf[2302]",
            "true",
            "offset",
            "30");
    assertThat(f.q()).isEqualTo("retard");
    assertThat(f.mine()).isTrue();
    assertThat(f.noMember()).isTrue();
    assertThat(f.members()).isEmpty();
    assertThat(f.noLabel()).isFalse();
    assertThat(f.labels()).containsExactly(3L);
    assertThat(f.status()).isEqualTo(Status.OPEN);
    assertThat(f.due()).containsExactlyInAnyOrder(Due.OVERDUE, Due.DAY);
    assertThat(f.customFields()).hasSize(2);
    assertThat(f.isEmpty()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — l'analyse est pure : deux appels identiques donnent des filtres égaux")
  void parseIsPure() {
    Map<String, List<String>> p = params("q", "a", "cf[1]", "x", "members", "1,2");
    assertThat(CardFilter.parse(p)).isEqualTo(CardFilter.parse(p));
    assertThat(p).containsOnlyKeys("q", "cf[1]", "members");
  }

  // ------------------------------------------------------------------ cf imbriqué profond (B9)

  /**
   * Analyse dans un fil à pile réduite (256 Ko) : un appel récursif profond y déborde à coup sûr.
   */
  private static CardFilter parseOnSmallStack(String key, String value) throws Throwable {
    CardFilter[] result = new CardFilter[1];
    Throwable[] failure = new Throwable[1];
    Thread thread =
        new Thread(
            null,
            () -> {
              try {
                result[0] = parse(key, value);
              } catch (Throwable t) { // NOSONAR : l'erreur (StackOverflowError) est l'objet du test
                failure[0] = t;
              }
            },
            "cf-profond",
            256L * 1024);
    thread.start();
    thread.join(30_000);
    assertThat(thread.isAlive()).as("l'analyse se termine").isFalse();
    if (failure[0] != null) {
      throw failure[0];
    }
    return result[0];
  }

  @ParameterizedTest(name = "[{index}] cf[1] + {0} paires []")
  @ValueSource(ints = {1100, 5_000, 100_000})
  @DisplayName(
      "SC-CARD-040 (B9) — cf[1] suivi de 1 100 paires [] (et bien davantage) : aucun StackOverflowError ni autre exception, dans un fil à pile de 256 Ko ; au-delà de 64 niveaux PHP ignore la variable")
  void veryDeepNestedKeyNeverOverflowsTheStack(int pairs) throws Throwable {
    CardFilter f = parseOnSmallStack("cf[1]" + "[]".repeat(pairs), "b");

    assertThat(f.customFields()).as("variable ignorée par PHP au-delà de 64 niveaux").isEmpty();
    assertThat(f.isEmpty()).isTrue();
  }

  @ParameterizedTest(name = "[{index}] {0} paires []")
  @ValueSource(ints = {1, 2, 10, 62, 63})
  @DisplayName(
      "SC-CARD-040 (B9) — cf[1] suivi de 1 à 63 paires [] (64 niveaux au plus) : tableau imbriqué, valeur « Array »")
  void nestedWithinPhpLimitBecomesArrayString(int pairs) {
    CardFilter f = parse("cf[1]" + "[]".repeat(pairs), "b");

    assertThat(f.customFields()).containsOnlyKeys(1L);
    assertThat(f.customFields().get(1L)).containsExactly("Array");
  }

  @ParameterizedTest(name = "[{index}] {0} paires []")
  @ValueSource(ints = {64, 65, 66, 200})
  @DisplayName(
      "SC-CARD-040 (B9) — cf[1] suivi de 64 paires [] ou plus (plus de 64 niveaux) : variable ignorée comme PHP (max_input_nesting_level = 64), les autres paramètres restent pris en compte")
  void beyondPhpLimitIsIgnored(int pairs) {
    CardFilter f = parse("cf[1]" + "[]".repeat(pairs), "b", "q", "x");

    assertThat(f.customFields()).isEmpty();
    assertThat(f.q()).isEqualTo("x");
  }

  @Test
  @DisplayName(
      "SC-CARD-040 (B9) — la limite de 64 niveaux compte tous les crochets, vides ou non : cf[1] + 63 × [a] est gardé (« Array »), + 64 × [a] est ignoré")
  void limitCountsNamedLevelsToo() {
    assertThat(parse("cf[1]" + "[a]".repeat(63), "b").customFields().get(1L))
        .containsExactly("Array");
    assertThat(parse("cf[1]" + "[a]".repeat(64), "b").customFields()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-040 (B9) — cf[1][a], cf[1][] et cf[1][a][z] (profondeurs 2 et 3) : valeur « Array » (B7 inchangé)")
  void shallowNestedStillBecomesArrayString() {
    assertThat(parse("cf[1][a]", "b").customFields().get(1L)).containsExactly("Array");
    assertThat(parse("cf[1][]", "b").customFields().get(1L)).containsExactly("Array");
    assertThat(parse("cf[1][a][z]", "b").customFields().get(1L)).containsExactly("Array");
  }
}

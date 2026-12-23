package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-039, troisième contre-revue : M3, mineurs 1 et 2 (décisions de Paul du 23/12/2026). */
class ExportThirdReviewBoundsTest {
  private static final int MAX_ELEMENTS = 200_000;
  private static final int MAX_TEXT = 4 * MIB;

  /** Longueur d'un nom de champ que board accepte : octets UTF-8 du nom décodé. */
  private static final int MAX_KEY_BYTES = 50_000;

  private static TrelloExportParser.Parsed parse(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW);
  }

  private static void refused(Map<String, Object> export) {
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  private static String description(Map<String, Object> export) {
    return parse(export).command().cards().getFirst().description();
  }

  /** Objet qui ne doit jamais être lu : le refus précède son tour. */
  private static Map<String, Object> neverRead() {
    return new AbstractMap<>() {
      @Override
      public Object get(Object key) {
        throw new AssertionError("élément lu après le dépassement de la borne : " + key);
      }

      @Override
      public Set<Map.Entry<String, Object>> entrySet() {
        throw new AssertionError("élément parcouru après le dépassement de la borne");
      }
    };
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> firstCard(Map<String, Object> export) {
    return (Map<String, Object>) array(export, "cards").getFirst();
  }

  private static Map<String, Object> link(String url) {
    return obj("url", url);
  }

  private static List<Object> links(int n, String url) {
    List<Object> out = arr();
    for (int i = 0; i < n; i++) {
      out.add(link(url));
    }
    return out;
  }

  private static Map<String, Object> withCard(String desc, List<Object> attachments) {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put("desc", desc);
    firstCard(export).put("attachments", attachments);
    return export;
  }

  /** Une liste et une carte, plus des éléments de checklist : {@code total} éléments produits. */
  private static Map<String, Object> withElements(int total) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "checklists").add(checklist(CARD_ID, total - 2));
    return export;
  }

  // ------------------------------------------------- M3 : longueur cumulée de la description

  /** Description attendue (PHP) : texte, séparateur, titre, une ligne par lien. */
  private static String expected(String desc, List<String> names, List<String> urls) {
    StringBuilder out = new StringBuilder(desc);
    if (PhpString.truthy(desc)) {
      out.append("\n\n---\n");
    }
    out.append("Liens (Trello) :\n");
    for (int i = 0; i < urls.size(); i++) {
      out.append(i == 0 ? "" : "\n")
          .append("- [")
          .append(names.get(i))
          .append("](")
          .append(urls.get(i))
          .append(')');
    }
    return out.toString();
  }

  private record Sized(Map<String, Object> export, String expected) {}

  /** Trois liens ; la dernière adresse est ajustée pour {@code bytes} octets UTF-8 en tout. */
  private static Sized sized(String desc, String unit, int bytes) {
    String name = unit.repeat(MIB / unit.getBytes(UTF_8).length);
    List<String> names = List.of(name, name, name);
    int rest = bytes - expected(desc, names, List.of("u", "u", "")).getBytes(UTF_8).length;
    List<String> urls = List.of("u", "u", "v".repeat(rest));
    List<Object> attachments = arr();
    for (int i = 0; i < 3; i++) {
      attachments.add(obj("name", names.get(i), "url", urls.get(i)));
    }
    String expected = expected(desc, names, urls);
    assertThat(expected.getBytes(UTF_8)).hasSize(bytes);
    return new Sized(withCard(desc, attachments), expected);
  }

  static Stream<Arguments> texts() {
    return Stream.of(
        Arguments.of("", "a"),
        Arguments.of("texte", "a"),
        Arguments.of("0", "a"),
        Arguments.of("é€", "é"),
        Arguments.of("texte", "€"),
        Arguments.of("texte", "\uD83D\uDE00"));
  }

  @ParameterizedTest(name = "desc « {0} », noms en « {1} »")
  @MethodSource("texts")
  @DisplayName("SC-IMPORT-039 — M3 : description de 4 Mio exactement, liens compris : inchangée")
  void exactlyFourMib(String desc, String unit) {
    Sized sized = sized(desc, unit, MAX_TEXT);
    assertThat(description(sized.export())).isEqualTo(sized.expected());
  }

  @ParameterizedTest(name = "desc « {0} », noms en « {1} »")
  @MethodSource("texts")
  @DisplayName("SC-IMPORT-039 — M3 : un octet de plus que 4 Mio, liens compris : refus")
  void oneByteOver(String desc, String unit) {
    refused(sized(desc, unit, MAX_TEXT + 1).export());
  }

  static Stream<Arguments> overBeforeTheEnd() {
    String mib = "u".repeat(MIB);
    return Stream.of(
        Arguments.of("liens de 1 Mio", "", links(5, mib)),
        Arguments.of("texte de 3 Mio puis liens de 1 Mio", "d".repeat(3 * MIB), links(2, mib)),
        Arguments.of(
            "texte proche de 4 Mio puis un lien", "d".repeat(MAX_TEXT - 10), links(1, mib)),
        Arguments.of("liens en « € »", "", links(3, "€".repeat(MIB / 2))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("overBeforeTheEnd")
  @DisplayName(
      "SC-IMPORT-039 — M3 : refus dès le dépassement, sans lire les liens suivants ni joindre")
  void refusedAsSoonAsOver(String what, String desc, List<Object> attachments) {
    attachments.add(neverRead());
    refused(withCard(desc, attachments));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — M3 : la borne de 4 Mio vaut par description, pas pour l'export")
  void boundIsPerDescription() {
    Map<String, Object> export = withCard("", links(3, "u".repeat(MIB)));
    Map<String, Object> second = card("5f00000000000000000000aa", 2);
    second.put("attachments", links(3, "u".repeat(MIB)));
    array(export, "cards").add(second);
    assertThat(parse(export).command().cards())
        .hasSize(2)
        .allSatisfy(c -> assertThat(c.description().length()).isGreaterThan(3 * MIB));
  }

  // ------------------------------------------------- M3 : les liens comptent dans les 200 000

  private static Map<String, Object> withElementsAndLink(int total) {
    Map<String, Object> export = withElements(total);
    firstCard(export).put("attachments", arr(link("x")));
    return export;
  }

  @Test
  @DisplayName("SC-IMPORT-039 — M3 : 200 000 éléments, lien compris : acceptés, inchangés")
  void linkJustUnder() {
    assertThat(description(withElementsAndLink(MAX_ELEMENTS - 1)))
        .isEqualTo("Liens (Trello) :\n- [Lien](x)");
  }

  @Test
  @DisplayName("SC-IMPORT-039 — M3 : un lien de pièce jointe de trop : refus")
  void linkCounts() {
    refused(withElementsAndLink(MAX_ELEMENTS));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — M3 : les liens de toutes les cartes s'additionnent")
  void linksSumAcrossCards() {
    Map<String, Object> export = withCard("", links(MAX_ELEMENTS / 2, "x"));
    Map<String, Object> second = card("5f00000000000000000000aa", 2);
    second.put("attachments", links(MAX_ELEMENTS / 2, "x"));
    array(export, "cards").add(second);
    refused(export);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — M3 : borne d'éléments atteinte par les liens : la suite n'est pas lue")
  void linksRefusedAsSoonAsOver() {
    List<Object> attachments = links(MAX_ELEMENTS, "x");
    attachments.add(neverRead());
    refused(withCard("", attachments));
  }

  // ------------------------------------------------- mineur 1 : report.unmatched

  private static Map<String, Object> unknown(int i) {
    return obj("id", "m" + i, "fullName", "Inconnu " + i);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — 200 000 éléments, membre non rapproché compris : acceptés")
  void unmatchedJustUnder() {
    Map<String, Object> export = withElements(MAX_ELEMENTS - 1);
    array(export, "members").add(unknown(1));
    assertThat(parse(export).report().membersUnmatched()).containsExactly("Inconnu 1");
  }

  @Test
  @DisplayName("SC-IMPORT-039 — un membre non rapproché de trop : refus")
  void unmatchedCounts() {
    Map<String, Object> export = withElements(MAX_ELEMENTS);
    array(export, "members").add(unknown(1));
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — membres non rapprochés : refus dès le 200 001e, la suite non lue")
  void unmatchedRefusedAsSoonAsOver() {
    Map<String, Object> export = Exports.export("Membres");
    for (int i = 0; i <= MAX_ELEMENTS; i++) {
      array(export, "members").add(unknown(i));
    }
    array(export, "members").add(neverRead());
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — liens, membres non rapprochés et checklists : même borne")
  void sharedBudget() {
    Map<String, Object> export = withElements(MAX_ELEMENTS - 2);
    firstCard(export).put("attachments", arr(link("x")));
    array(export, "members").add(unknown(1));
    assertThat(parse(export).command().cards()).hasSize(1);
    array(export, "members").add(unknown(2));
    refused(export);
  }

  // ------------------------------------------------- mineur 2 : clés de data

  /** Clé de {@code bytes} octets UTF-8, faite de {@code unit} complétée de « a ». */
  private static String key(String unit, int bytes) {
    int size = unit.getBytes(UTF_8).length;
    String key = unit.repeat(bytes / size) + "a".repeat(bytes % size);
    assertThat(key.getBytes(UTF_8)).hasSize(bytes);
    return key;
  }

  private static Map<String, Object> withAction(Map<String, Object> action) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action);
    return export;
  }

  private static Map<String, Object> renamed(Object oldName) {
    return withAction(action("updateCard", obj("old", obj("name", oldName))));
  }

  static Stream<String> units() {
    return Stream.of("a", "é", "€", "\uD83D\uDE00", "\u0001");
  }

  @ParameterizedTest
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — clé de data de 50 000 octets UTF-8 : acceptée, inchangée")
  void keyAtTheLimit(String unit) {
    Map<String, Object> value = obj(key(unit, MAX_KEY_BYTES), 0);
    assertThat(parse(renamed(value)).command().activities().getFirst().data())
        .containsEntry("from", value);
  }

  @ParameterizedTest
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — clé de data de 50 001 octets UTF-8 : refus")
  void keyOverTheLimit(String unit) {
    refused(renamed(obj(key(unit, MAX_KEY_BYTES + 1), 0)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — data.old.name avec une clé de 17 000 « € » : refus")
  void reviewerCase() {
    refused(renamed(obj("€".repeat(17_000), 0)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — clé trop longue en profondeur ou dans un autre champ : refus")
  void keyAnywhereInData() {
    Map<String, Object> bad = obj("€".repeat(17_000), 0);
    refused(renamed(arr(arr(obj("x", bad)))));
    Map<String, Object> member = action("addMemberToCard", obj("idMember", "inconnu"));
    member.put("member", obj("fullName", bad));
    refused(withAction(member));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — clé longue hors des données d'historique : export inchangé")
  void longKeyOutsideData() {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put("€".repeat(17_000), 0);
    assertThat(parse(export).command().cards()).hasSize(1);
  }
}

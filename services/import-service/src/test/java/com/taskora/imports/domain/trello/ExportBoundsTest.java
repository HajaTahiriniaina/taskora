package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.LABEL_ID;
import static com.taskora.imports.support.Exports.MEMBER_ID;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static com.taskora.imports.support.Exports.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-039 et bornes d'ID4 et d'ID5 (I-ADR-11), contrôlées par l'analyseur. */
class ExportBoundsTest {
  private static final int MAX_ELEMENTS = 200_000;

  private static TrelloExportParser.Parsed parsed(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW);
  }

  private static TrelloImportCommand parse(Map<String, Object> export) {
    return parsed(export).command();
  }

  private static void refused(Map<String, Object> export) {
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  /** Une liste et une carte, plus des éléments de checklist : {@code total} éléments produits. */
  private static Map<String, Object> withElements(int total) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "checklists").add(checklist(CARD_ID, total - 2));
    return export;
  }

  private static void addLabel(Map<String, Object> export) {
    array(export, "labels").add(obj("id", LABEL_ID, "name", "x", "color", "red"));
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> firstCard(Map<String, Object> export) {
    return (Map<String, Object>) array(export, "cards").getFirst();
  }

  @Test
  @DisplayName("SC-IMPORT-039 — exactement 200 000 éléments produits : acceptés")
  void exactlyTheBound() {
    TrelloImportCommand command = parse(withElements(MAX_ELEMENTS));
    assertThat(command.cards().getFirst().checklist()).hasSize(MAX_ELEMENTS - 2);
  }

  private static Arguments extra(String kind, Consumer<Map<String, Object>> add) {
    return Arguments.of(kind, add);
  }

  static Stream<Arguments> oneMoreOfEachKind() {
    return Stream.of(
        extra("élément de checklist", e -> array(e, "checklists").add(checklist(CARD_ID, 1))),
        extra("étiquette", ExportBoundsTest::addLabel),
        extra("liste", e -> array(e, "lists").add(obj("id", "autre", "name", "L", "pos", 2))),
        extra("carte", e -> array(e, "cards").add(card("5f00000000000000000000aa", 2))),
        extra(
            "commentaire",
            e -> array(e, "actions").add(action("commentCard", obj("text", "bonjour")))),
        extra(
            "activité",
            e -> array(e, "actions").add(action("createCard", obj("list", obj("name", "L"))))),
        extra(
            "fichier",
            e -> firstCard(e).put("attachments", arr(upload("5f00000000000000000000bb", 1)))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("oneMoreOfEachKind")
  @DisplayName("SC-IMPORT-039 — 200 001 éléments, chaque sorte comptée : refus")
  void oneMore(String kind, Consumer<Map<String, Object>> add) {
    Map<String, Object> export = withElements(MAX_ELEMENTS);
    add.accept(export);
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — l'étiquette d'une carte compte comme un élément")
  void cardLabelCounts() {
    Map<String, Object> export = withElements(MAX_ELEMENTS - 1);
    addLabel(export);
    assertThat(parse(export).labels()).hasSize(1);
    firstCard(export).put("idLabels", arr(LABEL_ID));
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — l'assigné d'une carte compte comme un élément")
  void assigneeCounts() {
    // liste, carte, MAX - 3 éléments de checklist et le membre rapproché : 200 000
    Map<String, Object> export = withElements(MAX_ELEMENTS - 1);
    array(export, "members").add(obj("id", MEMBER_ID, "fullName", "Alice Martin"));
    TrelloExportParser.Parsed parsed = parsed(export);
    assertThat(parsed.report().membersMatched()).containsExactly("Alice Martin");
    assertThat(parsed.command().cards().getFirst().checklist()).hasSize(MAX_ELEMENTS - 3);
    assertThat(parsed.command().cards().getFirst().assigneeIds()).isEmpty();
    firstCard(export).put("idMembers", arr(MEMBER_ID));
    refused(export);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — 2 000 cartes de même id × 2 000 éléments : refus avant l'allocation des éléments")
  void multiplicationRefusedBeforeAllocation() {
    Map<String, Object> export = Exports.export("Bombe");
    for (int i = 1; i <= 2_000; i++) {
      array(export, "cards").add(card(CARD_ID, i));
    }
    array(export, "checklists").add(checklist(CARD_ID, 2_000));
    com.sun.management.ThreadMXBean threads =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    long before = threads.getCurrentThreadAllocatedBytes();
    refused(export);
    // 4 000 000 d'éléments en coûteraient bien plus ; 200 000 en coûtent quelques dizaines de Mio.
    assertThat(threads.getCurrentThreadAllocatedBytes() - before).isLessThan(150L * MIB);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — cartes de même id sous la borne : chacune reçoit toutes les checklists (PHP)")
  void sameIdUnderTheBound() {
    Map<String, Object> export = Exports.export("Doublons");
    array(export, "cards").add(card(CARD_ID, 1));
    array(export, "cards").add(card(CARD_ID, 2));
    array(export, "checklists").add(checklist(CARD_ID, 3));
    array(export, "checklists").add(checklist(CARD_ID, 2));
    assertThat(parse(export).cards()).allSatisfy(c -> assertThat(c.checklist()).hasSize(5));
  }

  // ------------------------------------------------------------------ ID5 (bornes de la base)

  private static Map<String, Object> withFiles(Object... attachments) {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put("attachments", arr(attachments));
    return export;
  }

  private static Map<String, Object> withDescription(String description) {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put("desc", description);
    return export;
  }

  private static Map<String, Object> withComment(String text) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action("commentCard", obj("text", text)));
    return export;
  }

  private static Arguments bad(String what, Map<String, Object> export) {
    return Arguments.of(what, export);
  }

  static Stream<Arguments> refusedByTheDatabase() {
    Map<String, Object> negative = Exports.export("x");
    array(negative, "cards").add(card(CARD_ID, -1));
    Map<String, Object> overflow = Exports.export("x");
    array(overflow, "cards").add(card(CARD_ID, Integer.MAX_VALUE));
    Map<String, Object> free = card("5f00000000000000000000aa", 1);
    free.remove("idShort");
    array(overflow, "cards").add(free);
    Map<String, Object> noId = upload("x", 1);
    noId.remove("id");
    return Stream.of(
        bad("idShort négatif", negative),
        bad("numéro débordant l'INT après numérotation", overflow),
        bad("bytes au-dessus de l'INT", withFiles(upload("a1", 2_147_483_648L))),
        bad("bytes au-dessous de l'INT", withFiles(upload("a1", -2_147_483_649L))),
        bad("trelloId absent", withFiles(noId)),
        bad("trelloId vide", withFiles(upload("", 1))),
        bad("trelloId de 25 caractères", withFiles(upload("a".repeat(25), 1))),
        bad("trelloId en double", withFiles(upload("a1", 1), upload("a1", 2))),
        bad("description de plus de 4 Mio", withDescription("a".repeat(4 * MIB + 1))),
        bad(
            "description de plus de 4 Mio en octets UTF-8",
            withDescription("é".repeat(2 * MIB + 1))),
        bad("commentaire de plus de 4 Mio", withComment("a".repeat(4 * MIB + 1))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusedByTheDatabase")
  @DisplayName("SC-IMPORT-039 — ID5 : valeur que la base ou board refuserait → 400, pas 500")
  void id5Refused(String what, Map<String, Object> export) {
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : valeurs exactement aux bornes acceptées")
  void id5Accepted() {
    TrelloImportCommand files =
        parse(withFiles(upload("a".repeat(24), Integer.MAX_VALUE), upload("b", Integer.MIN_VALUE)));
    assertThat(files.files()).hasSize(2);
    assertThat(parse(withDescription("a".repeat(4 * MIB))).cards().getFirst().description())
        .hasSize(4 * MIB);
    assertThat(parse(withComment("a".repeat(4 * MIB))).comments().getFirst().content())
        .hasSize(4 * MIB);
    Map<String, Object> highest = Exports.export("x");
    array(highest, "cards").add(card(CARD_ID, Integer.MAX_VALUE - 1));
    assertThat(parse(highest).cardSeq()).isEqualTo(Integer.MAX_VALUE - 1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — ID5 : idShort 2147483647 seul, nextCardNumber déborderait l'INT → 400")
  void highestNumberLeavesNoNextNumber() {
    Map<String, Object> export = Exports.export("x");
    array(export, "cards").add(card(CARD_ID, Integer.MAX_VALUE));
    refused(export);
  }

  @ParameterizedTest(name = "{0} = \"7\"")
  @org.junit.jupiter.params.provider.ValueSource(strings = {"idShort", "pos"})
  @DisplayName("SC-IMPORT-039 — ID6 : idShort ou pos en chaîne numérique → 400")
  void numericStringRefused(String field) {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put(field, "7");
    refused(export);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — parité (I-ADR-11) : « cards » et « lists » objets vides valent des tableaux vides")
  void emptyObjectsAreEmptyArrays() {
    TrelloImportCommand command = parse(obj("name", "x", "lists", obj(), "cards", obj()));
    assertThat(command.lists()).isEmpty();
    assertThat(command.cards()).isEmpty();
  }

  @ParameterizedTest(name = "shortLink « {0} »")
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {"abc", "abcdefghi", "abcd-123", "abcd123é"})
  @DisplayName(
      "SC-IMPORT-039 — parité (I-ADR-11) : shortLink hors motif ignoré (board le refuserait)")
  void invalidShortLinkIgnored(String shortLink) {
    Map<String, Object> export = Exports.oneCard();
    firstCard(export).put("shortLink", shortLink);
    assertThat(parse(export).cards().getFirst().shortLink()).isNull();
  }
}

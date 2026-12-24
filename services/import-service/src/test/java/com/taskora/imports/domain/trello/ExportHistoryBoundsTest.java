package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-039 — toute valeur imbriquée (clé ou élément) des données d'historique compte dans la
 * borne des 200 000 éléments, pour tout l'export (seconde contre-revue B3).
 *
 * <p>Les cas « sous la borne » gardent quelques unités de marge : ils ne dépendent pas du décompte
 * ou non des clés de premier niveau de la donnée.
 */
class ExportHistoryBoundsTest {
  private static final int MAX = 200_000;

  private static TrelloImportCommand parse(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW)
        .command();
  }

  private static void refused(Map<String, Object> export) {
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  private static List<Object> copies(int n, Object value) {
    return new ArrayList<>(Collections.nCopies(n, value));
  }

  private static Map<String, Object> keys(int n) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < n; i++) {
      out.put("k" + i, 0);
    }
    return out;
  }

  private static Map<String, Object> renamed(Object oldName) {
    return action("updateCard", obj("old", obj("name", oldName)));
  }

  private static Map<String, Object> withActions(Object... actions) {
    Map<String, Object> export = Exports.oneCard();
    for (Object a : actions) {
      array(export, "actions").add(a);
    }
    return export;
  }

  static Stream<Arguments> underTheBound() {
    return Stream.of(
        Arguments.of("199 990 entiers", copies(MAX - 10, 0)),
        Arguments.of("99 990 objets {\"a\":0}", copies(MAX / 2 - 10, obj("a", 0))),
        Arguments.of("66 660 tableaux [[0]]", copies(MAX / 3 - 6, arr(arr(0)))),
        Arguments.of("un objet de 199 990 clés", keys(MAX - 10)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("underTheBound")
  @DisplayName("SC-IMPORT-039 — valeurs d'historique juste sous la borne : acceptées, inchangées")
  void acceptedJustUnder(String what, Object oldName) {
    TrelloImportCommand command = parse(withActions(renamed(oldName)));
    assertThat(command.activities()).hasSize(1);
    assertThat(command.activities().getFirst().data()).containsEntry("from", oldName);
  }

  static Stream<Arguments> overTheBound() {
    return Stream.of(
        Arguments.of("200 000 entiers", copies(MAX, 0)),
        Arguments.of("100 000 objets {\"a\":0} : la clé compte", copies(MAX / 2, obj("a", 0))),
        Arguments.of("66 667 tableaux [[0]]", copies(MAX / 3 + 1, arr(arr(0)))),
        Arguments.of("un objet de 200 000 clés", keys(MAX)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("overTheBound")
  @DisplayName("SC-IMPORT-039 — valeurs imbriquées d'historique au-delà de la borne : refus")
  void refusedOver(String what, Object oldName) {
    refused(withActions(renamed(oldName)));
  }

  static Stream<Arguments> otherSources() {
    List<Object> big = copies(MAX, 0);
    Map<String, Object> due = action("updateCard", obj("old", obj("due", "x")));
    @SuppressWarnings("unchecked")
    Map<String, Object> dueData = (Map<String, Object>) due.get("data");
    dueData.put("card", obj("id", CARD_ID, "due", big));
    Map<String, Object> member = action("addMemberToCard", obj("idMember", "inconnu"));
    member.put("member", obj("fullName", big));
    return Stream.of(
        Arguments.of("data.card.due", due),
        Arguments.of("member.fullName", member),
        Arguments.of("data.label.name", action("addLabelToCard", obj("label", obj("name", big)))),
        Arguments.of(
            "data.attachment.name",
            action("addAttachmentToCard", obj("attachment", obj("name", big)))),
        Arguments.of(
            "data.checkItem.name",
            action("updateCheckItemStateOnCard", obj("checkItem", obj("name", big)))),
        Arguments.of(
            "data.listBefore.name",
            action(
                "updateCard", obj("listBefore", obj("name", big), "listAfter", obj("name", "B")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("otherSources")
  @DisplayName("SC-IMPORT-039 — la borne vaut pour toute donnée d'activité, pas seulement old.name")
  void refusedWhateverTheField(String field, Map<String, Object> action) {
    refused(withActions(action));
  }

  private static Map<String, Object> actions(int n, int valuesEach) {
    Map<String, Object> export = Exports.oneCard();
    for (int i = 0; i < n; i++) {
      array(export, "actions").add(renamed(copies(valuesEach, 0)));
    }
    return export;
  }

  @Test
  @DisplayName("SC-IMPORT-039 — la borne additionne tout l'export : 19 actions de 10 000 valeurs")
  void sumUnderTheBound() {
    assertThat(parse(actions(19, 10_000)).activities()).hasSize(19);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — la borne additionne tout l'export : 20 actions de 10 000 valeurs")
  void sumOverTheBound() {
    refused(actions(20, 10_000));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — valeurs d'historique et autres éléments partagent la même borne : refus")
  void sharedWithOtherElements() {
    Map<String, Object> export = withActions(renamed(copies(10_000, 0)));
    array(export, "checklists").add(checklist(CARD_ID, MAX - 10_000));
    refused(export);
  }
}

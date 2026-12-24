package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.ActivitySizeExports.LIMIT;
import static com.taskora.imports.support.ActivitySizeExports.nameFor;
import static com.taskora.imports.support.ActivitySizeExports.sent;
import static com.taskora.imports.support.ActivitySizeExports.text;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.ActivitySizeExports;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-039, ID5 (décision du 23/12/2026, {@code aff573a}) : la donnée d'une activité, telle
 * qu'envoyée à board, pèse 4 Mio d'octets UTF-8 au plus ; au-delà, l'analyseur refuse.
 */
class ExportActivitySizeTest {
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

  private static void acceptedAtTheLimit(Map<String, Object> export) {
    var activities = parse(export).activities();
    assertThat(activities).hasSize(1);
    assertThat(sent(activities.getFirst().data())).isEqualTo(LIMIT);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : nom de 9 M de « é » repris 3 fois (mesure) → refus")
  void measuredName() {
    refused(ActivitySizeExports.measured(3));
  }

  /** Unités d'un, deux, trois et quatre octets, puis caractères échappés par JSON. */
  static Stream<Arguments> units() {
    return Stream.of(
        Arguments.of("ASCII", "a"),
        Arguments.of("é", "é"),
        Arguments.of("€", "€"),
        Arguments.of("hors BMP", "😀"),
        Arguments.of("guillemet", "\""),
        Arguments.of("barre inverse", "\\"),
        Arguments.of("saut de ligne", "\n"),
        Arguments.of("caractère de contrôle", "\u0001"),
        Arguments.of("barre oblique, non échappée à l'envoi", "/"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité de 4 Mio exactement, acceptée")
  void exactLimit(String label, String unit) {
    acceptedAtTheLimit(ActivitySizeExports.member(nameFor(unit, LIMIT)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité de 4 Mio + 1 octet → refus")
  void oneByteOver(String label, String unit) {
    refused(ActivitySizeExports.member(nameFor(unit, LIMIT + 1)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : renommage, ancien et nouveau nom de 4 Mio en tout, accepté")
  void twoFieldsAtTheLimit() {
    int texts = LIMIT - sent(obj("from", "", "to", ""));
    acceptedAtTheLimit(ActivitySizeExports.renamed(text("é", 2 * MIB), text("a", texts - 2 * MIB)));
  }

  static Stream<Arguments> severalFields() {
    String half = "a".repeat(5 * MIB / 2);
    return Stream.of(
        Arguments.of(
            "renommage, 4 Mio + 1",
            ActivitySizeExports.renamed(
                text("é", 2 * MIB),
                text("a", LIMIT + 1 - sent(obj("from", "", "to", "")) - 2 * MIB))),
        Arguments.of("renommage, deux noms de 2,5 Mio", ActivitySizeExports.renamed(half, half)),
        Arguments.of("déplacement, deux listes de 2,5 Mio", ActivitySizeExports.moved(half, half)),
        Arguments.of(
            "étiquette : le nom seul tient, la couleur fait dépasser",
            ActivitySizeExports.label(nameFor("a", LIMIT))),
        Arguments.of(
            "tableau imbriqué de 1 000 textes de 5 Kio",
            ActivitySizeExports.renamedArray(1_000, "a".repeat(5 * 1024))),
        Arguments.of("100 clés de 45 000 octets", ActivitySizeExports.renamedKeys(100, 45_000)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("severalFields")
  @DisplayName("SC-IMPORT-039 — ID5 : plusieurs champs qui dépassent ensemble → refus")
  void severalFieldsTogether(String label, Map<String, Object> export) {
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : la borne vaut par activité, pas pour leur somme")
  void boundIsPerActivity() {
    Map<String, Object> export = ActivitySizeExports.member(nameFor("a", 3 * MIB));
    List<Object> actions = Exports.array(export, "actions");
    actions.add(actions.getFirst());
    actions.add(actions.getFirst());
    assertThat(parse(export).activities()).hasSize(3);
  }
}

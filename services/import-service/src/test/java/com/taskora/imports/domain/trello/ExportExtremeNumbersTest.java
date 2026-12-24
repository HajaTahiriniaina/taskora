package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-039 — ID5 : nombres extrêmes refusés par l'analyseur, sans autre exception. */
class ExportExtremeNumbersTest {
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

  private static Map<String, Object> renamed(Object oldName) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action("updateCard", obj("old", obj("name", oldName))));
    return export;
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : idList à exposant positif extrême : refus")
  @SuppressWarnings("unchecked")
  void extremeExponent() {
    Map<String, Object> export = Exports.oneCard();
    ((Map<String, Object>) array(export, "cards").getFirst())
        .put("idList", new BigDecimal("10e2147483647"));
    refused(export);
  }

  @ParameterizedTest(name = "old.name = {0}")
  @ValueSource(strings = {"9223372036854775808", "-9223372036854775809"})
  @DisplayName("SC-IMPORT-039 — ID5 : old.name entier hors long : refus")
  void integerBeyondLong(String number) {
    refused(renamed(new BigInteger(number)));
  }

  @ParameterizedTest(name = "old.name = {0}")
  @ValueSource(longs = {Long.MAX_VALUE, Long.MIN_VALUE})
  @DisplayName("SC-IMPORT-039 — ID5 : old.name aux bornes de long : accepté")
  void integerAtLongBounds(long number) {
    assertThat(parse(renamed(number)).activities()).hasSize(1);
  }
}

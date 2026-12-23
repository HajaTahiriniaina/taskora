package com.taskora.imports.api;

import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-039 vu de l'utilisateur : 400, board jamais appelé (seconde contre-revue B3, m2). */
class ImportHistoryBoundsIT extends ImportWebTestBase {
  private void assertRefused(byte[] export) {
    HttpResponse<String> r = importFile(export);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", Fixtures.NOT_AN_EXPORT)));
    assertThat(BOARD.connections()).as("aucun appel à board").isZero();
    HttpResponse<String> next = importFile(Exports.bytes(Exports.oneCard()));
    assertThat(next.statusCode()).as("service sain : " + next.body()).isEqualTo(201);
  }

  private static byte[] renamed(Object oldName) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action("updateCard", obj("old", obj("name", oldName))));
    return Exports.bytes(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — old.name de 1 240 000 objets {\"a\":0} : 400, board jamais appelé")
  void historyValueBomb() {
    List<Object> bomb = new ArrayList<>(Collections.nCopies(1_240_000, obj("a", 0)));
    byte[] export = renamed(bomb);
    assertThat(export.length).isLessThan(20 * MIB);
    assertRefused(export);
  }

  @ParameterizedTest(name = "old.name = {0}")
  @ValueSource(strings = {"9223372036854775808", "-9223372036854775809"})
  @DisplayName("SC-IMPORT-039 — ID5 : old.name entier hors long : 400, jamais 500")
  void integerBeyondLong(String number) {
    assertRefused(renamed(new java.math.BigInteger(number)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : old.name flottant hors bornes (1e400) : 400, jamais 500")
  void floatOutOfRange() {
    // Écrit dans le texte JSON : aucune valeur Java finie ne se sérialise en 1e400.
    String export = new String(renamed("__OLD__"), StandardCharsets.UTF_8);
    assertThat(export).containsOnlyOnce("\"__OLD__\"");
    assertRefused(export.replace("\"__OLD__\"", "1e400").getBytes(StandardCharsets.UTF_8));
  }

  @ParameterizedTest(name = "idList = {0}")
  @ValueSource(strings = {"10e2147483647", "1.0e-2147483647"})
  @DisplayName("SC-IMPORT-039 — ID5 : idList à exposant extrême : 400, jamais 500")
  void extremeExponent(String idList) {
    String export =
        "{\"name\":\"x\",\"lists\":[{\"id\":\"a\",\"name\":\"L\",\"pos\":1}],"
            + "\"cards\":[{\"id\":\"c\",\"idShort\":1,\"name\":\"n\",\"idList\":"
            + idList
            + "}]}";
    assertRefused(export.getBytes(StandardCharsets.UTF_8));
  }
}

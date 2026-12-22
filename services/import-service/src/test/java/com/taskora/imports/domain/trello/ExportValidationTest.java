package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Fixtures.NOT_AN_EXPORT;
import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.OWNER;
import static com.taskora.imports.support.Fixtures.PARIS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.PhpOracle;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-028 (critique, IF4, EI2) — validation de forme de l'analyseur : messages exacts, aucune
 * commande produite. Divergences voulues nommées : EI2 (type inattendu, date illisible → 400 au
 * lieu de 500) et ID3 ({@code idShort} non entier : PHP lit 0).
 */
class ExportValidationTest {
  private static Object json(String text) {
    return PhpOracle.JSON.readValue(text, Object.class);
  }

  private static void refused(Object export) {
    assertThatThrownBy(
            () -> new TrelloExportParser(PARIS).parse(export, OWNER, Fixtures.knownUsers(), NOW))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(NOT_AN_EXPORT);
  }

  static Stream<Arguments> invalidShapes() {
    return Stream.of(
        Arguments.of("[] (tableau JSON vide)", "[]"),
        Arguments.of("[1, 2] (tableau JSON)", "[1, 2]"),
        Arguments.of("objet vide", "{}"),
        Arguments.of("sans lists", "{\"name\":\"x\",\"cards\":[]}"),
        Arguments.of("sans cards", "{\"name\":\"x\",\"lists\":[]}"),
        Arguments.of("sans name", "{\"lists\":[],\"cards\":[]}"),
        Arguments.of("name nul", "{\"name\":null,\"lists\":[],\"cards\":[]}"),
        Arguments.of("lists texte", "{\"name\":\"x\",\"lists\":\"a\",\"cards\":[]}"),
        Arguments.of("cards nul", "{\"name\":\"x\",\"lists\":[],\"cards\":null}"),
        Arguments.of("EI2 name tableau", "{\"name\":[\"a\"],\"lists\":[],\"cards\":[]}"),
        Arguments.of("EI2 name objet", "{\"name\":{\"a\":1},\"lists\":[],\"cards\":[]}"),
        Arguments.of(
            "EI2 lists contenant un scalaire", "{\"name\":\"x\",\"lists\":[1],\"cards\":[]}"),
        Arguments.of(
            "EI2 cards contenant un scalaire", "{\"name\":\"x\",\"lists\":[],\"cards\":[\"c\"]}"),
        Arguments.of(
            "EI2/ID3 idShort texte",
            "{\"name\":\"x\",\"lists\":[{\"id\":\"l\",\"name\":\"L\",\"pos\":1}],\"cards\":[{\"id\":\"c\",\"idList\":\"l\",\"name\":\"C\",\"idShort\":\"x\"}]}"),
        Arguments.of(
            "EI2 due illisible",
            "{\"name\":\"x\",\"lists\":[{\"id\":\"l\",\"name\":\"L\",\"pos\":1}],\"cards\":[{\"id\":\"c\",\"idList\":\"l\",\"name\":\"C\",\"due\":\"pas une date\"}]}"),
        Arguments.of(
            "EI2 due nombre",
            "{\"name\":\"x\",\"lists\":[{\"id\":\"l\",\"name\":\"L\",\"pos\":1}],\"cards\":[{\"id\":\"c\",\"idList\":\"l\",\"name\":\"C\",\"due\":12}]}"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidShapes")
  @DisplayName(
      "SC-IMPORT-028 forme invalide : 400 « Ce fichier n'est pas un export JSON de tableau Trello. »")
  void invalidShape(String label, String text) {
    refused(json(text));
  }

  @Test
  @DisplayName("SC-IMPORT-028 aucune commande n'est produite pour un export refusé")
  void noCommandProduced() {
    TrelloExportParser parser = new TrelloExportParser(PARIS);
    var json = json("{\"name\":[\"a\"],\"lists\":[],\"cards\":[]}");
    assertThatThrownBy(() -> parser.parse(json, OWNER, Fixtures.knownUsers(), NOW))
        .isInstanceOf(ImportValidationException.class);
  }

  @Test
  @DisplayName("SC-IMPORT-028 export minimal valide : accepté")
  void minimalValid() {
    var parsed =
        new TrelloExportParser(PARIS)
            .parse(
                json("{\"name\":\"x\",\"lists\":[],\"cards\":[]}"),
                OWNER,
                Fixtures.knownUsers(),
                NOW);
    assertThat(parsed.command().board().title()).isEqualTo("x");
    assertThat(parsed.command().cards()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-028 EI2 / ID3 : l'oracle montre que PHP ne répond pas 400 sur ces entrées")
  void phpDivergencesAreReal() {
    List<JsonNode> results = PhpOracle.results("t0-import.json");
    JsonNode idShort = byName(results, "id3-idshort-text");
    assertThat(PhpOracle.threw(idShort)).as("ID3 : PHP lit (int)\"x\" = 0 et numérote").isFalse();
    assertThat(idShort.get("result").get("cards").get(0).get("number").asInt()).isEqualTo(1);
    JsonNode due = byName(results, "ei2-due-invalid");
    assertThat(PhpOracle.threw(due)).as("EI2 : PHP lève (500)").isTrue();
    assertThat(due.get("exception").asString()).contains("DateMalformedStringException");
    JsonNode name = byName(results, "ei2-name-array");
    assertThat(name.get("warnings").asInt()).as("EI2 : avertissement PHP").isPositive();
    assertThat(name.get("result").get("board").get("title").asString()).isEqualTo("Array");
  }

  private static JsonNode byName(List<JsonNode> results, String name) {
    return results.stream()
        .filter(r -> r.get("name").asString().equals(name))
        .findFirst()
        .orElseThrow();
  }
}

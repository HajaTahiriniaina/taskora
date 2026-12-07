package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import com.taskora.board.support.T3Matrix;
import com.taskora.board.support.T3Requests.Paths;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-CARD-050 — types JSON inattendus sur chaque route T3 : U13 (corps JSON qui n'est pas un objet
 * → 400 {@code JSON invalide.}), corps non JSON, E22 (chaîne exigée), E23 (booléen exigé, {@code
 * null} compris), H1 (type de {@code value} selon le type du champ), E22 des options (H3). Chaque
 * refus : 400 et message exacts, aucune écriture (pas d'écriture partielle), jamais de 5xx. Les
 * identifiants invalides (E12) sont dans {@code ErrorFormatIT#t3BadId…}.
 */
class T3JsonTypesIT extends T3ApiTestBase {
  private static final String INVALID_JSON = "JSON invalide.";
  private static final List<String> NOT_OBJECT =
      List.of("[]", "[1]", "[{\"name\":\"x\"}]", "\"x\"", "42", "true", "null");
  private static final List<String> NOT_JSON = List.of("{", "{\"name\":", "name=x", "{'a':1}");

  private static String notString(String name) {
    return "Le champ \"" + name + "\" doit être une chaîne de caractères.";
  }

  private static String notBoolean(String name) {
    return "Le champ \"" + name + "\" doit être un booléen.";
  }

  /** Corps des routes T3 à corps (méthode, chemin) avec la ressource d'Alice. */
  static Stream<Arguments> bodyRoutesAndShapes() {
    List<Arguments> out = new ArrayList<>();
    for (T3Matrix.Op op : T3Matrix.operations()) {
      if (!op.hasBody()) {
        continue;
      }
      for (String body : NOT_OBJECT) {
        out.add(Arguments.of(op.operationId() + " ← " + body, op, body));
      }
      for (String body : NOT_JSON) {
        out.add(Arguments.of(op.operationId() + " ← " + body, op, body));
      }
    }
    return out.stream();
  }

  private static Arguments c(String method, String path, String body, String message) {
    return Arguments.of(method + " " + path + " ← " + body, method, path, body, message);
  }

  /** Cas E22, E23, H1 et H3 : méthode, chemin, corps, message attendu (400). */
  static Stream<Arguments> typeCases() {
    String labels = Paths.labels(T3Fixture.BOARD);
    String label = Paths.label(T3Fixture.LABEL_E);
    String fields = Paths.customFields(T3Fixture.BOARD);
    String field = Paths.customField(T3Fixture.FIELD_SELECT);
    int card = T3Fixture.CARD_BLANK;
    String checklist = Paths.checklist(T3Fixture.CARD_CHECKLIST);
    String item = Paths.checklistItem(T3Fixture.ITEM_ONE);
    String c21 = "\"" + "c".repeat(21) + "\"";
    return Stream.of(
        // étiquettes
        c("POST", labels, "{\"name\":1}", notString("name")),
        c("POST", labels, "{\"name\":{\"a\":1}}", notString("name")),
        c("POST", labels, "{\"name\":\"x\",\"color\":1}", notString("color")),
        c("POST", labels, "{\"name\":\"x\",\"color\":false}", notString("color")),
        c("POST", labels, "{\"name\":\"x\",\"color\":" + c21 + "}", "Couleur invalide."),
        c("PATCH", label, "{\"name\":[]}", notString("name")),
        c("PATCH", label, "{\"color\":1.5}", notString("color")),
        c("PATCH", label, "{\"color\":" + c21 + "}", "Couleur invalide."),
        // champs
        c("POST", fields, "{\"name\":\"x\",\"type\":1}", "Type de champ invalide."),
        c("POST", fields, "{\"name\":\"x\",\"type\":[\"text\"]}", "Type de champ invalide."),
        c("POST", fields, "{\"name\":true}", notString("name")),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":\"a\"}",
            "Le champ \"options\" doit être un tableau."),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":7}",
            "Le champ \"options\" doit être un tableau."),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":[null]}",
            "Chaque option doit être un objet."),
        c("POST", fields, "{\"name\":\"x\",\"options\":[[]]}", "Chaque option doit être un objet."),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":[{\"id\":1,\"label\":\"A\"}]}",
            notString("options.id")),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":[{\"label\":true}]}",
            notString("options.label")),
        c(
            "POST",
            fields,
            "{\"name\":\"x\",\"options\":[{\"label\":\"A\",\"color\":1}]}",
            notString("options.color")),
        c("POST", fields, "{\"name\":\"x\",\"showOnCard\":null}", notBoolean("showOnCard")),
        c("POST", fields, "{\"name\":\"x\",\"showOnCard\":\"false\"}", notBoolean("showOnCard")),
        c("POST", fields, "{\"name\":\"x\",\"showOnCard\":0}", notBoolean("showOnCard")),
        c("PATCH", field, "{\"name\":5}", notString("name")),
        c("PATCH", field, "{\"options\":{}}", "Le champ \"options\" doit être un tableau."),
        c("PATCH", field, "{\"options\":[\"a\"]}", "Chaque option doit être un objet."),
        c("PATCH", field, "{\"showOnCard\":null}", notBoolean("showOnCard")),
        c("PATCH", field, "{\"showOnCard\":1}", notBoolean("showOnCard")),
        // valeurs (H1)
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_TEXT),
            "{\"value\":1}",
            notString("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_TEXT),
            "{\"value\":true}",
            notString("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_TEXT),
            "{\"value\":[\"x\"]}",
            notString("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_URL),
            "{\"value\":{}}",
            notString("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_CHECKBOX),
            "{\"value\":1}",
            notBoolean("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_CHECKBOX),
            "{\"value\":\"true\"}",
            notBoolean("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_CHECKBOX),
            "{\"value\":[]}",
            notBoolean("value")),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_SELECT),
            "{\"value\":true}",
            "Option inconnue."),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_SELECT),
            "{\"value\":[\"dup\"]}",
            "Option inconnue."),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_DATE),
            "{\"value\":20261201}",
            "Date invalide."),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_DATE),
            "{\"value\":true}",
            "Date invalide."),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_NUMBER),
            "{\"value\":{}}",
            "Valeur numérique attendue."),
        c(
            "PUT",
            Paths.customValue(card, T3Fixture.FIELD_NUMBER),
            "{\"value\":false}",
            "Valeur numérique attendue."),
        // checklist
        c("POST", checklist, "{\"content\":1}", notString("content")),
        c("POST", checklist, "{\"content\":{}}", notString("content")),
        c("PATCH", item, "{\"content\":false}", notString("content")),
        c("PATCH", item, "{\"done\":null}", notBoolean("done")),
        c("PATCH", item, "{\"done\":\"1\"}", notBoolean("done")),
        c("PATCH", item, "{\"done\":1,\"content\":\"x\"}", notBoolean("done")),
        c("PATCH", item, "{\"done\":true,\"content\":1}", notString("content")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("bodyRoutesAndShapes")
  @DisplayName(
      "SC-CARD-050 (U13) — corps JSON non objet ou non JSON sur chaque route T3 à corps → 400"
          + " « JSON invalide. », aucune écriture, jamais de 5xx")
  void notAnObject(String name, T3Matrix.Op op, String body) {
    assertNoWrites(() -> {
      Response r = send(op.method(), owner(), op.alicePath(), body);
      assertError(r, 400, INVALID_JSON);
    });
    assertStatus(
        send(op.method(), owner(), op.alicePath(), op.body("valide")), op.spec().nominalStatus());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("typeCases")
  @DisplayName(
      "SC-CARD-050 (E22, E23, H1, H3) — type JSON inattendu → 400 et message exacts du contrat,"
          + " aucune écriture partielle, jamais de 5xx")
  void unexpectedType(String name, String method, String path, String body, String message) {
    assertNoWrites(() -> {
      Response r = send(method, owner(), path, body);
      assertThat(r.statusCode()).as("jamais de 5xx : %s", r.asString()).isLessThan(500);
      assertError(r, 400, message);
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-050 — corps vide : traité comme {} (parité) ; sur les routes de création il donne"
          + " le 400 « obligatoire », sur PATCH un 200 sans écriture, sur PUT un effacement")
  void emptyBodyIsEmptyObject() {
    assertNoWrites(() -> {
      assertError(
          t3.createLabel(owner(), T3Fixture.BOARD, null),
          400,
          "Le champ \"name\" est obligatoire.");
      assertError(
          t3.createField(owner(), T3Fixture.BOARD, null),
          400,
          "Le champ \"name\" est obligatoire.");
      assertError(
          t3.addItem(owner(), T3Fixture.CARD_CHECKLIST, null),
          400,
          "Le champ \"content\" est obligatoire.");
      assertStatus(t3.updateLabel(owner(), T3Fixture.LABEL_E, null), 200);
      assertStatus(t3.updateField(owner(), T3Fixture.FIELD_F, null), 200);
      assertStatus(t3.updateItem(owner(), T3Fixture.ITEM_ONE, null), 200);
      assertStatus(t3.setValue(owner(), T3Fixture.CARD_BLANK, T3Fixture.FIELD_F, null), 200);
    });
  }

  @Test
  @DisplayName("SC-CARD-050 — clés inconnues ignorées : {name:\"x\", extra:[1]} → 201")
  void unknownKeysIgnored() {
    assertStatus(t3.createLabel(owner(), T3Fixture.BOARD, "{\"name\":\"x\",\"extra\":[1]}"), 201);
    assertStatus(
        t3.addItem(owner(), T3Fixture.CARD_CHECKLIST, "{\"content\":\"x\",\"extra\":{}}"), 201);
  }
}

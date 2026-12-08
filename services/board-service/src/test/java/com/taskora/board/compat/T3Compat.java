package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Aides des tests de compatibilité de la tranche T3 : comparaison des deux amonts sur la même base
 * avec la seule règle propre à T3 (B-ADR-15 point 13) : dans {@code customValues}, les nombres sont
 * comparés <b>par valeur</b> ({@code BigDecimal.compareTo}), car board-service relit le texte
 * stocké ({@code 1000.0}) et Symfony l'expose sans {@code .0} ({@code 1000}). Les octets stockés
 * sont prouvés à part (oracle, {@link CustomValueCompatTest}).
 *
 * <p>Les classes {@code compat} de T3 ne jouent leurs routes que si {@code
 * -Dcompat.t3.enabled=true} (demande CI B9). Amont attendu des routes T3 derrière nginx : {@code
 * -Dcompat.board.t3=board|api} (défaut {@code api}).
 */
final class T3Compat {
  private T3Compat() {}

  static String t3Upstream() {
    return System.getProperty("compat.board.t3", "api");
  }

  // ------------------------------------------------------------------ écritures (API d'un amont)

  static JsonNode createLabel(String base, Account who, int board, String body) {
    Response r = send(base, who, "POST", "/api/boards/" + board + "/labels", body);
    assertThat(r.statusCode()).as("étiquette sur %s : %s", base, r.asString()).isEqualTo(201);
    return json(r);
  }

  static JsonNode createField(String base, Account who, int board, String body) {
    Response r = send(base, who, "POST", "/api/boards/" + board + "/custom-fields", body);
    assertThat(r.statusCode()).as("champ sur %s : %s", base, r.asString()).isEqualTo(201);
    return json(r);
  }

  static Response putValue(String base, Account who, int card, int field, String rawValue) {
    return send(
        base,
        who,
        "PUT",
        "/api/cards/" + card + "/custom-fields/" + field,
        "{\"value\":" + rawValue + "}");
  }

  static JsonNode addItem(String base, Account who, int card, String content) {
    Response r =
        send(base, who, "POST", "/api/cards/" + card + "/checklist", body("content", content));
    assertThat(r.statusCode()).as("checklist sur %s : %s", base, r.asString()).isEqualTo(201);
    return json(r);
  }

  /** Corps JSON d'une paire nom, valeur chaîne. */
  static String body(String name, String value) {
    return "{\"" + name + "\":" + CompatStack.JSON.writeValueAsString(value) + "}";
  }

  // ------------------------------------------------------------------ comparaison

  /**
   * Copie dans laquelle chaque nombre d'un objet {@code customValues} devient {@code "<n:valeur>"}
   * (valeur décimale canonique : {@code 1000} et {@code 1000.0} sont égaux) ; avec {@code
   * renameKeys}, les clés de {@code customValues} (ids de champs) deviennent leur rang numérique
   * ({@code cv#0}, {@code cv#1}…) pour comparer deux jumeaux.
   */
  static JsonNode byValue(JsonNode n, boolean renameKeys) {
    if (n == null) {
      return null;
    }
    JsonNode out = n.deepCopy();
    walk(out, renameKeys);
    return out;
  }

  private static void walk(JsonNode n, boolean renameKeys) {
    if (n instanceof ObjectNode o) {
      for (String name : List.copyOf(o.propertyNames())) {
        JsonNode child = o.get(name);
        if ("customValues".equals(name) && child instanceof ObjectNode values) {
          o.set(name, customValues(values, renameKeys));
        } else {
          walk(child, renameKeys);
        }
      }
    } else if (n instanceof ArrayNode a) {
      a.forEach(c -> walk(c, renameKeys));
    }
  }

  private static ObjectNode customValues(ObjectNode values, boolean renameKeys) {
    List<String> keys = new ArrayList<>(values.propertyNames());
    keys.sort((x, y) -> Long.compare(Long.parseLong(x), Long.parseLong(y)));
    ObjectNode out = CompatStack.JSON.createObjectNode();
    for (int i = 0; i < keys.size(); i++) {
      JsonNode v = values.get(keys.get(i));
      String key = renameKeys ? "cv#" + i : keys.get(i);
      if (v.isNumber()) {
        out.put(key, "<n:" + canonical(v.decimalValue()) + ">");
      } else {
        out.set(key, v);
      }
    }
    return out;
  }

  private static String canonical(BigDecimal d) {
    return d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
  }

  /**
   * Même requête sur les deux amonts (même base) : statut et JSON identiques (nombres par valeur).
   */
  static void assertSame(Account who, String method, String path, String body) {
    Response s = send(SYMFONY, who, method, path, body);
    Response b = send(BOARD, who, method, path, body);
    assertThat(b.statusCode())
        .as("%s %s : statut (Symfony : %s)", method, path, s.asString())
        .isEqualTo(s.statusCode());
    assertThat(byValue(json(b), false))
        .as("%s %s : corps", method, path)
        .isEqualTo(byValue(json(s), false));
  }

  /** Réponse conservée d'une étape de jumeau. */
  record Step(String label, int status, JsonNode body) {}

  /** Journal des étapes d'un jumeau (normalisation de T2 puis règles de T3). */
  static final class Recorder {
    final List<Step> steps = new ArrayList<>();

    Response record(String label, Response r) {
      JsonNode body = r.asString() == null || r.asString().isEmpty() ? null : json(r);
      steps.add(new Step(label, r.statusCode(), T2Compat.normalized(byValue(body, true))));
      return r;
    }
  }

  /** Scénario rejoué sur chaque jumeau. */
  interface Script {
    void run(T2Compat.Side side, Recorder rec);
  }

  /**
   * Deux jumeaux (un tableau par amont, mêmes membres), {@code script} rejoué sur chacun ; statuts
   * et corps normalisés identiques étape par étape. Rend le nombre d'étapes comparées.
   */
  static int twin(String title, Account owner, Account member, Script script) {
    Recorder onSymfony = new Recorder();
    Recorder onBoard = new Recorder();
    for (String base : new String[] {SYMFONY, BOARD}) {
      int board = T2Compat.createBoard(base, owner, title);
      T2Compat.addMember(owner, board, member);
      T2Compat.Side side =
          new T2Compat.Side(
              base, board, T2Compat.listIds(T2Compat.getBoard(base, owner, board)), owner, member);
      script.run(side, SYMFONY.equals(base) ? onSymfony : onBoard);
    }
    assertThat(onBoard.steps).hasSameSizeAs(onSymfony.steps);
    for (int i = 0; i < onSymfony.steps.size(); i++) {
      Step s = onSymfony.steps.get(i);
      Step b = onBoard.steps.get(i);
      assertThat(b.label()).isEqualTo(s.label());
      assertThat(b.status())
          .as("%s : statut (Symfony : %s)", s.label(), s.body())
          .isEqualTo(s.status());
      assertThat(b.body()).as("%s : corps", s.label()).isEqualTo(s.body());
    }
    return onSymfony.steps.size();
  }
}

package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.domain.model.CustomValueNormalizationTest;
import com.taskora.board.support.T3Oracle;
import com.taskora.board.support.T3Oracle.ValueCase;
import io.restassured.response.Response;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-044, SC-CARD-020 — valeurs écrites par les deux amonts sur la même base, pour chaque
 * entrée NON divergente de l'oracle PHP ({@code t3-values.json}, entrées « volatile » exclues) :
 * une carte écrite par Symfony, une par board-service, dans une liste qui leur est propre. Même
 * statut et même message ; valeur relue identique par les deux amonts (nombres par valeur) ; et
 * octets stockés identiques, sondés par les filtres de Symfony et de board-service : {@code
 * cf[<champ>]} (égalité exacte au JSON stocké : chaînes et {@code true}) et {@code q} (LIKE sur le
 * texte stocké : nombres, {@code 1000.0} ≠ {@code 1000}). La preuve octet pour octet complète est
 * unitaire ({@code CustomValueNormalizationTest}).
 *
 * <p>Joué avec {@code -Dcompat.t3.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
class CustomValueCompatTest {
  /** Entrées divergentes : celles de {@code CustomValueNormalizationTest#DIVERGENT_ENTRIES}. */
  private static final Set<String> DIVERGENT =
      CustomValueNormalizationTest.DIVERGENT_ENTRIES.keySet();

  private enum Type {
    TEXT,
    NUMBER,
    DATE,
    CHECKBOX,
    SELECT,
    URL
  }

  static Account alice;
  static int board;
  static final Map<Type, Integer> FIELDS = new EnumMap<>(Type.class);

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Valeurs T3");
    board = T2Compat.createBoard(SYMFONY, alice, "Valeurs T3");
    for (Type t : Type.values()) {
      String body =
          t == Type.SELECT
              ? "{\"name\":\""
                  + T3Oracle.fieldName()
                  + "\",\"type\":\"select\",\"options\":"
                  + T3Oracle.values().get("selectOptions")
                  + "}"
              : "{\"name\":\""
                  + T3Oracle.fieldName()
                  + "\",\"type\":\""
                  + t.name().toLowerCase(java.util.Locale.ROOT)
                  + "\"}";
      FIELDS.put(t, T3Compat.createField(SYMFONY, alice, board, body).get("id").asInt());
    }
  }

  static Stream<Arguments> cases() {
    List<Arguments> out = new ArrayList<>();
    for (ValueCase c : T3Oracle.valueCases()) {
      if (!c.volatileEntry() && !DIVERGENT.contains(c.id())) {
        out.add(Arguments.of(c.id(), c));
      }
    }
    return out.stream();
  }

  private static int newList(String title) {
    Response r =
        send(
            SYMFONY,
            alice,
            "POST",
            "/api/boards/" + board + "/lists",
            T3Compat.body("title", title));
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    return json(r).get("id").asInt();
  }

  private static List<Integer> found(String base, int list, String query) {
    Response r = send(base, alice, "GET", "/api/lists/" + list + "/cards?" + query, null);
    assertThat(r.statusCode()).as("%s ?%s : %s", base, query, r.asString()).isEqualTo(200);
    List<Integer> ids = new ArrayList<>();
    json(r).get("items").forEach(i -> ids.add(i.get("id").asInt()));
    return ids;
  }

  /**
   * Borne de la chaîne de requête des sondes {@code cf[…]} : sous la limite d'en-tête de Tomcat
   * (U22) et sous celle de FrankenPHP, qui répond 431 à 24 Ko. Au-delà, la sonde {@code cf[…]} est
   * remplacée par une sonde {@code q} sur un fragment des octets stockés.
   */
  private static final int CF_PROBE_MAX_QUERY = 4096;

  /**
   * Plus long fragment du JSON stocké (guillemets retirés) sans {@code \}, {@code %} ni {@code _}
   * (échappements JSON et jokers de LIKE).
   */
  private static String longestPlainFragment(String stored) {
    String inner = stored.substring(1, stored.length() - 1);
    String best = "";
    for (String part : inner.split("[\\\\%_]")) {
      if (part.length() > best.length()) {
        best = part;
      }
    }
    return best;
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-CARD-044 — entrée de l'oracle écrite par Symfony et par board-service : même statut,"
          + " même valeur relue des deux côtés, mêmes octets sondés par cf[…] et q")
  void sameStoredValueFromBothUpstreams(String id, ValueCase c) {
    Type type = Type.valueOf(c.type().toUpperCase(java.util.Locale.ROOT));
    int field = FIELDS.get(type);
    int list = newList("Entrée " + id);
    int bySymfony = T2Compat.createCard(SYMFONY, alice, list, "S").get("id").asInt();
    int byBoard = T2Compat.createCard(SYMFONY, alice, list, "B").get("id").asInt();
    Response s =
        send(
            SYMFONY, alice, "PUT", "/api/cards/" + bySymfony + "/custom-fields/" + field, c.body());
    Response b =
        send(BOARD, alice, "PUT", "/api/cards/" + byBoard + "/custom-fields/" + field, c.body());
    assertThat(b.statusCode())
        .as("%s : statut (Symfony : %s)", id, s.asString())
        .isEqualTo(s.statusCode());
    if (s.statusCode() != 200) {
      assertThat(json(b)).as("%s : message", id).isEqualTo(json(s));
      return;
    }
    String key = String.valueOf(field);
    for (String reader : new String[] {SYMFONY, BOARD}) {
      JsonNode vs =
          T3Compat.byValue(T2Compat.getCard(reader, alice, bySymfony), false).get("customValues");
      JsonNode vb =
          T3Compat.byValue(T2Compat.getCard(reader, alice, byBoard), false).get("customValues");
      assertThat(vb.get(key)).as("%s : valeur relue par %s", id, reader).isEqualTo(vs.get(key));
    }
    if (!"set".equals(c.status())) {
      return;
    }
    String stored = c.stored();
    JsonNode decoded = CompatStack.JSON.readTree(stored);
    for (String reader : new String[] {SYMFONY, BOARD}) {
      if (decoded.isString()
          && !decoded.asString().isBlank()
          && !decoded.asString().contains(",")
          && decoded.asString().equals(decoded.asString().strip())) {
        String cf = "cf%5B" + field + "%5D=" + enc(decoded.asString());
        if (cf.length() <= CF_PROBE_MAX_QUERY) {
          assertThat(found(reader, list, cf))
              .as("%s : cf exact sur les octets %s (%s)", id, stored, reader)
              .containsExactlyInAnyOrder(bySymfony, byBoard);
        } else {
          String fragment = longestPlainFragment(stored);
          assertThat(fragment)
              .as("%s : fragment des octets stockés pour la sonde q (cf[…] trop long)", id)
              .hasSizeGreaterThanOrEqualTo(4);
          assertThat(found(reader, list, "q=" + enc(fragment)))
              .as(
                  "%s : q « %s » sur les octets stockés (%s) ; cf[…] de %s caractères au-delà de"
                      + " %s (U22 de Tomcat ; FrankenPHP répond 431 à 24 Ko)",
                  id, fragment, reader, cf.length(), CF_PROBE_MAX_QUERY)
              .containsExactlyInAnyOrder(bySymfony, byBoard);
        }
      } else if (decoded.isNumber() || decoded.isBoolean()) {
        assertThat(found(reader, list, "q=" + enc(stored)))
            .as("%s : q sur les octets %s (%s)", id, stored, reader)
            .containsExactlyInAnyOrder(bySymfony, byBoard);
      }
    }
  }
}

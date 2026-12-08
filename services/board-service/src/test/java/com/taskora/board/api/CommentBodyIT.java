package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Json;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import com.taskora.board.support.T4Oracle;
import com.taskora.board.support.T4Oracle.Entry;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-002, SC-COMMENT-018, SC-COMMENT-012 — corps de {@code POST /api/cards/{id}/comments} :
 * messages exacts du contrat ({@code CommentBodyInvalid}), {@code trim} de PHP (U+00A0 non blanc),
 * E22, U13, corps vide ; aucune écriture sur un refus ; jamais 5xx ; 150 000 points de code → 201,
 * tronqué à 100 000 avant le nettoyage.
 */
class CommentBodyIT extends T4ApiTestBase {
  private static final String REQUIRED = "Le champ \"content\" est obligatoire.";
  private static final String EMPTY = "Le commentaire est vide.";
  private static final String NOT_STRING =
      "Le champ \"content\" doit être une chaîne de caractères.";
  private static final String INVALID_JSON = "JSON invalide.";

  static Stream<Arguments> refusedBodies() {
    return Stream.of(
        Arguments.of("{}", REQUIRED),
        Arguments.of("{\"content\":null}", REQUIRED),
        Arguments.of("{\"content\":\"\"}", REQUIRED),
        Arguments.of("{\"content\":\" \\t\\n\\r\\u0000\\u000b\"}", REQUIRED),
        Arguments.of("{\"other\":\"x\"}", REQUIRED),
        Arguments.of("{\"content\":\"<p></p>\"}", EMPTY),
        Arguments.of("{\"content\":\"<p><script>alert(1)</script></p>\"}", EMPTY),
        Arguments.of("{\"content\":\"<p> </p>\"}", EMPTY),
        Arguments.of("{\"content\":12}", NOT_STRING),
        Arguments.of("{\"content\":0}", NOT_STRING),
        Arguments.of("{\"content\":true}", NOT_STRING),
        Arguments.of("{\"content\":false}", NOT_STRING),
        Arguments.of("{\"content\":1.5}", NOT_STRING),
        Arguments.of("{\"content\":[\"t4-secret-x\"]}", NOT_STRING),
        Arguments.of("{\"content\":{\"a\":\"t4-secret-x\"}}", NOT_STRING),
        Arguments.of("[]", INVALID_JSON),
        Arguments.of("[{\"content\":\"t4-secret-x\"}]", INVALID_JSON),
        Arguments.of("\"t4-secret-x\"", INVALID_JSON),
        Arguments.of("12", INVALID_JSON),
        Arguments.of("null", INVALID_JSON),
        Arguments.of("true", INVALID_JSON),
        Arguments.of("pas du json", INVALID_JSON),
        Arguments.of("{\"content\":", INVALID_JSON),
        Arguments.of("{\"content\":\"t4-secret-x\"} x", INVALID_JSON));
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("refusedBodies")
  @DisplayName(
      "SC-COMMENT-002 / SC-COMMENT-018 — corps refusé : 400 et message exact (obligatoire, vide, E22, U13), aucune écriture, aucune inspection")
  void refused(String body, String message) {
    assertNoWrites(() -> assertError(t4.addComment(carla(), T4Fixture.CARD, body), 400, message));
    assertThat(StorageInspectionStub.calls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-002 — corps vide (aucun octet) → {} : 400 Le champ \"content\" est obligatoire. (parité)")
  void emptyBody() {
    assertNoWrites(() -> {
      RawResponse r = raw("POST", carla(), "/api/cards/" + T4Fixture.CARD + "/comments", "");
      assertThat(r.status()).isEqualTo(400);
      assertThat(json(r.body()))
          .isEqualTo(JSON.readTree("{\"error\":" + Json.write(REQUIRED) + "}"));
    });
    assertNoWrites(() -> assertError(t4.addComment(carla(), T4Fixture.CARD, null), 400, REQUIRED));
  }

  static Stream<Entry> requiredEntries() {
    return T4Oracle.entries().stream().filter(e -> "required".equals(e.group()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("requiredEntries")
  @DisplayName(
      "SC-COMMENT-002 — statut identique à Symfony sur les entrées « obligatoire » de l'oracle (trim de PHP : U+00A0 et U+2003 non blancs, NUL et VT blancs)")
  void sameStatusAsSymfony(Entry e) {
    String body = e.input() == null ? "{\"content\":null}" : content(e.input());
    if (e.ok()) {
      Map<String, StorageInspectionStub.Obj> table = StorageInspectionStub.table();
      for (T4Oracle.Found f : e.found()) {
        T4Oracle.Stored s = e.context().storage().get(f.key());
        table.put(f.key(), s == null ? null : new StorageInspectionStub.Obj(s.type(), s.size()));
      }
      StorageInspectionStub.objects(table);
      Response r = t4.addComment(carla(), T4Fixture.CARD_BLANK, body);
      assertStatus(r, 201);
      String stored = json(r).get("content").asString();
      String expected = e.text("content");
      if (expected != null && !e.out().get("isHtml").asBoolean()) {
        assertThat(stored).as("%s : texte stocké", e).isEqualTo(expected);
      }
    } else {
      assertNoWrites(() ->
          assertError(
              t4.addComment(carla(), T4Fixture.CARD_BLANK, body),
              400,
              e.status().substring("400:".length())));
    }
  }

  @Test
  @DisplayName(
      "SC-COMMENT-002 — U+00A0 entouré d'espaces : non blanc pour le trim de PHP → 201, contenu stocké de l'oracle (req-006)")
  void nbspAloneIsAccepted() {
    T4Oracle.Entry e = T4Oracle.entry("req-006");
    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD, Objects.requireNonNull(e.input())), 201);
    assertThat(body.get("content").asString()).isEqualTo(e.text("content"));
  }

  @Test
  @DisplayName("SC-COMMENT-018 — clés en trop ignorées, content valide : 201 ; jamais 5xx")
  void extraKeysIgnored() {
    assertStatus(
        t4.addComment(
            carla(),
            T4Fixture.CARD,
            "{\"content\":\"<p>t4-secret-x</p>\",\"author\":1,\"cardId\":99,\"attachments\":[1]}"),
        201);
    Map<String, Object> row = comments(T4Fixture.CARD).getLast();
    assertThat(((Number) row.get("author_id")).intValue()).isEqualTo(3);
  }

  // ------------------------------------------------------------------ taille (SC-COMMENT-012)

  @Test
  @DisplayName(
      "SC-COMMENT-012 — texte de 150 000 points de code (emoji compris) → 201, stocké tronqué à 100 000 points de code")
  void longTextTruncated() {
    String input = "t4-secret-" + "😀".repeat(75_000) + "é".repeat(75_000);
    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD_BLANK, input), 201);
    String stored = body.get("content").asString();
    assertThat(stored.codePointCount(0, stored.length())).isEqualTo(100_000);
    assertThat(stored).isEqualTo(input.substring(0, input.offsetByCodePoints(0, 100_000)));
    String row = String.valueOf(comments(T4Fixture.CARD_BLANK).getFirst().get("content"));
    assertThat(row).isEqualTo(stored);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-012 — HTML de 150 000 emoji : 100 000 points de code, puis 200 000 octets avant le nettoyage (B-ADR-7) → 201, contenu nettoyé ≤ 200 000 octets + balises fermées")
  void longHtmlTruncatedTwice() {
    Entry e = T4Oracle.entry("len-002");
    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD_BLANK, e.input()), 201);
    String stored = body.get("content").asString();
    assertThat(stored.codePointCount(0, stored.length()))
        .isEqualTo(e.out().get("contentCodePoints").asInt());
    assertThat(stored.getBytes(StandardCharsets.UTF_8).length)
        .isEqualTo(e.out().get("contentBytes").asInt());
  }

  @Test
  @DisplayName(
      "SC-COMMENT-012 — 150 000 points de code passent en corps JSON (la limite 431 porte sur la ligne de requête, pas sur le corps) : jamais 413 ni 5xx")
  void bigBodyIsNotRejected() {
    String input = "t4-secret-" + "a".repeat(150_000);
    RawResponse r =
        raw("POST", carla(), "/api/cards/" + T4Fixture.CARD_BLANK + "/comments", content(input));
    assertThat(r.status()).isEqualTo(201);
    assertThat(
            BoardDatabase.count(
                "SELECT CHAR_LENGTH(content) FROM taskora.comment WHERE card_id = ?",
                T4Fixture.CARD_BLANK))
        .isEqualTo(100_000);
  }
}

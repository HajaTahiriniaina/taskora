package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.body;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.LotBRichTextCorpus;
import com.taskora.board.support.LotBRichTextCorpus.Case;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-005 (renommer et décrire : titre, description nettoyée, activités, cas limites) et
 * SC-CARD-041 (nettoyage HTML de bout en bout sur le corpus partagé). Les réponses sont validées
 * contre {@code CardDetail}. Les contrôles de types, d'ordre des erreurs et d'absence d'écriture
 * partielle sont dans {@code JsonTypesIT} ; les échéances dans {@code CardDueDateIT}.
 */
@Import(SqlCounter.class)
class UpdateCardIT extends T2ApiTestBase {
  private static final int CARD = T2Fixture.CARD_DETAIL;

  private Response patch(String body) {
    return t2.updateCard(owner(), CARD, body);
  }

  // ------------------------------------------------------------------ SC-CARD-005

  @Test
  @DisplayName(
      "SC-CARD-005 — titre et description : <script> supprimé, activités « renamed {from,to} » puis « description »")
  void renameAndDescribe() {
    long before = LotBCards.lastActivityId();
    Response r =
        patch(
            "{\"title\":\"Nouveau titre\",\"description\":\"<p>Texte <script>alert(1)</script></p>\"}");
    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("title").asString()).isEqualTo("Nouveau titre");
    assertThat(LotBHtmlTrees.canonical(card.get("description").asString()))
        .isEqualTo(LotBHtmlTrees.canonical("<p>Texte </p>"));
    assertThat(LotBCards.descriptionRaw(CARD)).doesNotContain("script").doesNotContain("alert");
    assertThat(LotBCards.descriptionRaw(CARD)).isEqualTo(card.get("description").asString());
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(
        entries.getFirst(), "renamed", "{\"from\":\"Carte T2-A\",\"to\":\"Nouveau titre\"}", 1);
    LotBCards.assertEntry(entries.get(1), "description", "[]", 1);
    assertThat(card.get("id").asInt()).isEqualTo(CARD);
    assertThat(card.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(LotBCards.idsOf(card.get("attachments"))).containsExactly(5004, 5003, 5002, 5001);
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — titre : rogné comme trim de PHP (espace, \\t, \\n, \\r, \\0, \\x0B), tronqué à 255 points de code")
  void titleIsTrimmedAndTruncated() {
    assertStatus(patch("{\"title\":\"  \\u0000\\u000B Nouveau \\n\\r\\t \"}"), 200);
    assertThat(LotBCards.titleRaw(CARD)).isEqualTo("Nouveau");
    String accented = "é".repeat(300);
    long before = LotBCards.lastActivityId();
    Response r = patch(body("title", accented));
    assertStatus(r, 200);
    assertThat(json(r).get("title").asString()).isEqualTo("é".repeat(255));
    assertThat(
            BoardDatabase.count("SELECT CHAR_LENGTH(title) FROM taskora.card WHERE id = ?", CARD))
        .isEqualTo(255);
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "renamed",
        "{\"from\":\"Nouveau\",\"to\":\"" + "\\u00e9".repeat(255) + "\"}",
        1);
    assertStatus(patch(body("title", "😀".repeat(300))), 200);
    assertThat(
            BoardDatabase.count("SELECT CHAR_LENGTH(title) FROM taskora.card WHERE id = ?", CARD))
        .as("points de code, pas unités UTF-16")
        .isEqualTo(255);
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — title:\"\" ou blancs → 400 « Le champ \"title\" est obligatoire. », rien d'écrit")
  void emptyTitleIsRefused() {
    assertNoWrites(() -> {
      assertError(patch("{\"title\":\"\"}"), 400, "Le champ \"title\" est obligatoire.");
      assertError(
          patch("{\"title\":\"  \\t\\n\\u0000 \"}"), 400, "Le champ \"title\" est obligatoire.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — description réduite à <p></p> → null ; l'ancienne valeur non nulle produit une entrée « description »")
  void emptyEditorBecomesNull() {
    long before = LotBCards.lastActivityId();
    Response r = patch("{\"description\":\"<p></p>\"}");
    assertStatus(r, 200);
    assertThat(json(r).get("description").isNull()).isTrue();
    assertThat(LotBCards.descriptionRaw(CARD)).isNull();
    assertThat(LotBCards.typesSince(before, CARD)).containsExactly("description");
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — description identique après nettoyage → aucune activité ; description absente → inchangée")
  void identicalDescriptionWritesNoActivity() {
    assertStatus(patch("{\"description\":\"<p>Nouveau</p>\"}"), 200);
    long before = LotBCards.lastActivityId();
    assertStatus(patch("{\"description\":\"<p>Nouveau</p>\"}"), 200);
    assertStatus(patch("{\"description\":\"  <p>Nouveau</p>  \"}"), 200);
    assertStatus(patch("{\"description\":\"<p onclick=\\\"x()\\\">Nouveau</p>\"}"), 200);
    assertStatus(patch("{\"title\":\"Carte T2-A\"}"), 200);
    assertThat(LotBCards.activitiesSince(before, CARD))
        .as("même valeur après nettoyage : aucune entrée")
        .isEmpty();
    assertThat(LotBCards.descriptionRaw(CARD)).isEqualTo("<p>Nouveau</p>");
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — description Markdown ou texte : stockée telle quelle (rognée), « description » écrite ; null, \"\" et blancs → null")
  void markdownAndNullDescriptions() {
    long before = LotBCards.lastActivityId();
    assertStatus(patch(body("description", "  # Titre\n\n**gras** <b>x</b>  ")), 200);
    assertThat(LotBCards.descriptionRaw(CARD)).isEqualTo("# Titre\n\n**gras** <b>x</b>");
    assertStatus(patch("{\"description\":null}"), 200);
    assertThat(LotBCards.descriptionRaw(CARD)).isNull();
    assertStatus(patch("{\"description\":\"texte\"}"), 200);
    assertStatus(patch("{\"description\":\"\"}"), 200);
    assertThat(LotBCards.descriptionRaw(CARD)).isNull();
    assertStatus(patch("{\"description\":\"texte\"}"), 200);
    assertStatus(patch("{\"description\":\" \\n\\t\"}"), 200);
    assertThat(LotBCards.descriptionRaw(CARD)).isNull();
    assertThat(LotBCards.typesSince(before, CARD))
        .containsExactly(
            "description",
            "description",
            "description",
            "description",
            "description",
            "description");
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — corps vide ou {} : 200, carte inchangée, aucune activité, aucune écriture ; clés inconnues ou d'identité ignorées")
  void emptyBodyAndUnknownKeys() {
    assertNoWrites(() -> {
      assertStatus(t2.updateCard(owner(), CARD, null), 200);
      assertStatus(patch("{}"), 200);
      assertStatus(patch("{\"inconnu\":1,\"x\":[1,2]}"), 200);
    });
    Map<String, Object> row =
        BoardDatabase.query(
                "SELECT id, number, position, list_id, board_id, created_by_id FROM taskora.card WHERE id = ?",
                CARD)
            .getFirst();
    Response r =
        patch(
            "{\"id\":9999,\"number\":77,\"position\":5,\"listId\":2203,\"boardId\":2102,\"createdBy\":2,"
                + "\"archivedAt\":\"2026-01-01T00:00:00Z\",\"deletedAt\":\"2026-01-01T00:00:00Z\","
                + "\"title\":\"Titre seul\"}");
    assertStatus(r, 200);
    assertThat(
            BoardDatabase.query(
                    "SELECT id, number, position, list_id, board_id, created_by_id FROM taskora.card WHERE id = ?",
                    CARD)
                .getFirst())
        .as("id, numéro, position, liste, tableau, créateur : jamais modifiables par PATCH")
        .isEqualTo(row);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.card WHERE id = ? AND archived_at IS NULL AND deleted_at IS NULL",
                CARD))
        .isEqualTo(1);
    assertThat(json(r).get("title").asString()).isEqualTo("Titre seul");
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = T2Actor.class,
      names = {"OWNER", "ADMIN", "MEMBER", "MEMBER_2"})
  @DisplayName(
      "SC-CARD-005 — tout membre modifie la carte ; l'acteur de l'historique est l'appelant")
  void anyMemberCanEdit(T2Actor actor) {
    long before = LotBCards.lastActivityId();
    assertStatus(t2.updateCard(token(actor), CARD, body("title", "Par " + actor.name())), 200);
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "renamed",
        "{\"from\":\"Carte T2-A\",\"to\":\"Par " + actor.name() + "\"}",
        actor.userId());
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — carte archivée modifiable (200) ; carte dans la corbeille → 404 « Cet élément est dans la corbeille. », rien d'écrit")
  void archivedIsEditableTrashedIsNot() {
    assertStatus(
        t2.updateCard(owner(), T2Fixture.CARD_ARCHIVED_1, body("title", "Archivée renommée")), 200);
    assertThat(LotBCards.titleRaw(T2Fixture.CARD_ARCHIVED_1)).isEqualTo("Archivée renommée");
    assertThat(BoardDatabase.count("SELECT position FROM taskora.card WHERE id = 3006"))
        .as("une carte archivée garde la position −1")
        .isEqualTo(-1);
    assertNoWrites(() -> {
      assertError(
          t2.updateCard(owner(), T2Fixture.CARD_TRASHED, body("title", "x")),
          404,
          "Cet élément est dans la corbeille.");
      assertError(
          t2.updateCard(owner(), 3320, body("title", "x")),
          404,
          "Cet élément est dans la corbeille.");
    });
  }

  /**
   * Clause SET (en minuscules) d'un {@code UPDATE <schéma>.card SET … WHERE …} ; {@code null} pour
   * toute autre instruction.
   */
  private static String setClauseOfCardUpdate(String sql) {
    String text = sql.strip().toLowerCase(java.util.Locale.ROOT);
    if (!text.startsWith("update ")) {
      return null;
    }
    int set = text.indexOf(" set ");
    int where = text.indexOf(" where ", set + 1);
    if (set < 0 || where < 0) {
      return null;
    }
    String table =
        text.substring("update ".length(), set).strip().replace("`", "").replace("\"", "");
    if (!table.endsWith("card") || table.contains(" ")) {
      return null;
    }
    return text.substring(set + " set ".length(), where).strip();
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — UPDATE partiel : seule la colonne title est écrite quand seul le titre change (B-ADR-1)")
  void partialUpdateWritesOnlyTheChangedColumns() {
    SqlCounter.reset();
    assertStatus(patch(body("title", "Un autre titre")), 200);
    List<String> setClauses = new ArrayList<>();
    for (String sql : SqlCounter.statements()) {
      String clause = setClauseOfCardUpdate(sql);
      if (clause != null) {
        setClauses.add(clause);
      }
    }
    assertThat(setClauses).as("un UPDATE de card").hasSize(1);
    String set = setClauses.getFirst();
    assertThat(set).contains("title");
    for (String other :
        List.of(
            "description",
            "due_date",
            "completed",
            "cover",
            "priority",
            "position",
            "list_id",
            "number",
            "created_at",
            "archived_at",
            "deleted_at")) {
      assertThat(set).as("colonne %s non réécrite", other).doesNotContain(other);
    }
  }

  // ------------------------------------------------------------------ SC-CARD-041 : bout en bout

  @Test
  @DisplayName(
      "SC-CARD-041 — corpus partagé de bout en bout : description enregistrée par PATCH = arbre de Symfony (texte hérité tel quel, null pour un éditeur vide), jamais d'erreur")
  void descriptionMatchesSymfonyOnTheWholeCorpus() {
    List<String> failures = new ArrayList<>();
    for (Case c : LotBRichTextCorpus.all()) {
      String requestBody = body("description", c.input());
      Response r = t2.updateCard(owner(), CARD, requestBody);
      if (r.statusCode() != 200) {
        failures.add(c.id() + " : statut " + r.statusCode());
        continue;
      }
      String stored = LotBCards.descriptionRaw(CARD);
      JsonNode answered = json(r).get("description");
      String shown = answered.isNull() ? null : answered.asString();
      if (c.expected() == null) {
        if (stored != null || shown != null) {
          failures.add(c.id() + " : attendu null");
        }
      } else if (stored == null) {
        failures.add(c.id() + " : null stocké, texte attendu");
      } else if (!c.html()) {
        if (!stored.equals(c.expected())) {
          failures.add(c.id() + " : texte hérité modifié");
        }
      } else {
        String diff = LotBHtmlTrees.firstDifference(c.expected(), stored);
        if (diff != null) {
          failures.add(c.id() + " : " + diff);
        }
      }
      if (stored != null && !stored.equals(shown)) {
        failures.add(c.id() + " : la réponse n'est pas ce qui est stocké");
      }
    }
    assertThat(failures).as("écarts avec Symfony").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — description HTML de plus de 200 000 octets : 200, tronquée à 200 000 octets avant l'analyse (comportement réel de Symfony), jamais 400 ni 413")
  void oversizedDescriptionIsTruncatedNotRefused() {
    Case big = LotBRichTextCorpus.byId("big-03");
    assertThat(big.input().length()).isEqualTo(250_000);
    Response r = patch(body("description", big.input()));
    assertStatus(r, 200);
    String stored = LotBCards.descriptionRaw(CARD);
    assertThat(stored).startsWith("<p>").endsWith("</p>");
    assertThat(stored.chars().filter(ch -> ch == 'a').count()).isEqualTo(199_997);
    Case legacy = LotBRichTextCorpus.byId("big-05");
    assertStatus(patch(body("description", legacy.input())), 200);
    assertThat(LotBCards.descriptionRaw(CARD))
        .as("texte brut de 300 000 caractères : stocké entier")
        .hasSize(300_000);
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — XSS stocké : aucune des sorties du corpus ne contient on*, javascript:, url(, iframe ou svg quand l'entrée est du HTML")
  void storedDescriptionsAreSafe() {
    List<String> failures = new ArrayList<>();
    for (Case c : LotBRichTextCorpus.group("xss")) {
      if (!c.html()) {
        continue;
      }
      assertStatus(patch(body("description", c.input())), 200);
      String stored = LotBCards.descriptionRaw(CARD);
      if (stored == null) {
        continue;
      }
      String lower = stored.toLowerCase(java.util.Locale.ROOT);
      for (String bad :
          List.of(
              "javascript:",
              "url(",
              "<iframe",
              "<svg",
              "<script",
              " onerror",
              " onclick",
              " onload",
              " onmouseover",
              " onfocus")) {
        if (lower.contains(bad)) {
          failures.add(c.id() + " contient " + bad);
        }
      }
    }
    assertThat(failures).isEmpty();
  }
}

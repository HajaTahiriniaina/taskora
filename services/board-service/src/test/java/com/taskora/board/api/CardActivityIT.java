package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.body;
import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.SymfonyQueryErrors;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-ACTIVITY-001 à 004 (côté back : entrées exactes, pagination par curseur, acteurs particuliers,
 * accès) et SC-ACTIVITY-008 (côté back seul : historique mêlé de board-service et de Symfony dans
 * la même seconde, curseur {@code before} sans doublon ni trou). {@code data} est comparée octet
 * par octet pour ce que board-service écrit (encodage de PHP, R5, {@code []} pour une entrée sans
 * donnée). Le miroir des deux backends est écrit par le lot D.
 */
@Import(SqlCounter.class)
class CardActivityIT extends T2ApiTestBase {
  private static final int RICH = T2Fixture.CARD_DETAIL; // 3001 : 12 entrées
  private static final int HISTORY_75 = T2Fixture.CARD_HISTORY_75; // 3004 : 75 entrées

  private JsonNode page(int cardId, String... queryPairs) {
    Response r = t2.activity(owner(), cardId, params(queryPairs));
    assertStatus(r, 200);
    return json(r);
  }

  private static String item(
      int id, String type, String data, JsonNode actor, String createdAtParis) {
    return "{\"id\":%d,\"type\":\"%s\",\"data\":%s,\"actor\":%s,\"createdAt\":\"%s\"}"
        .formatted(id, type, data, actor, createdAtParis);
  }

  // ------------------------------------------------------------------ contenu exact

  @Test
  @DisplayName(
      "SC-ACTIVITY-004 — historique complet de la carte riche : ordre createdAt puis id décroissants, data relue telle qu'écrite ({} pour [] ), acteurs utilisateur, externe (Trello) et supprimé exacts")
  void fullPage() {
    String expected =
        "{\"items\":["
            + item(7010, "completed", "{}", LotBCards.user(1), "2026-11-22T08:00:00+01:00")
            + ","
            + item(
                7012,
                "label_added",
                "{\"name\":\"Urgent\",\"color\":\"#ef4444\"}",
                LotBCards.user(1),
                "2026-11-21T09:00:00+01:00")
            + ","
            + item(
                7011,
                "priority",
                "{\"to\":\"high\"}",
                LotBCards.user(2),
                "2026-11-21T09:00:00+01:00")
            + ","
            + item(
                7007,
                "moved",
                "{\"from\":\"Backlog\",\"to\":\"À faire\"}",
                LotBCards.user(1),
                "2026-11-21T09:00:00+01:00")
            + ","
            + item(
                7006,
                "checklist_done",
                "{\"item\":\"Écrire le plan\"}",
                LotBCards.user(3),
                "2026-11-21T09:00:00+01:00")
            + ","
            + item(
                7005,
                "attachment",
                "{\"name\":\"plan.pdf\"}",
                LotBCards.user(1),
                "2026-11-21T09:00:00+01:00")
            + ","
            + item(
                7004,
                "cover_set",
                "{\"image\":\"/uploads/t2/photo-couverture.png\"}",
                LotBCards.user(1),
                "2026-11-20T10:15:00+01:00")
            + ","
            + item(
                7003,
                "member_added",
                "{\"name\":\"Carla Membre\"}",
                LotBCards.user(1),
                "2026-11-20T10:10:00+01:00")
            + ","
            + item(
                7002,
                "renamed",
                "{\"from\":\"Café\",\"to\":\"Thé\"}",
                LotBCards.user(2),
                "2026-11-20T10:05:00+01:00")
            + ","
            + item(
                7001,
                "created",
                "{\"list\":\"À faire\"}",
                LotBCards.user(1),
                "2026-11-20T10:00:00+01:00")
            + ","
            + item(
                7009,
                "renamed",
                "{\"from\":\"Brouillon\",\"to\":\"Carte T2-A\"}",
                LotBCards.deletedActor(),
                "2026-11-19T08:00:00+01:00")
            + ","
            + item(
                7008,
                "created",
                "{\"list\":\"Import\"}",
                LotBCards.externalActor("Trello"),
                "2026-07-14T09:15:00+02:00")
            + "],\"hasMore\":false}";
    JsonNode actual = page(RICH);
    assertThat(LotBCards.idsOf(actual.get("items")))
        .containsExactlyElementsOf(T2Fixture.DETAIL_ACTIVITY_ORDER);
    assertThat(actual).isEqualTo(LotBCards.tree(expected));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-004 — acteur supprimé : {id:0, name:\"Utilisateur supprimé\"} sans clé external ; acteur externe : external:true ; l'acteur externe l'emporte même si actor_id est renseigné")
  void particularActors() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.user (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES (30, 'ephemere@exemple.test', 'Éphémère', 'x', '#123456', '[]', '2026-01-01 00:00:00')");
    LotBCards.insertActivityLikeSymfony(
        8001, 3005, "created", "{\"list\":\"À faire\"}", 30, "2026-11-25 10:00:00");
    JsonNode before = page(3005);
    assertThat(before.get("items").get(0).get("actor").get("name").asString())
        .isEqualTo("Éphémère");
    BoardDatabase.rootExecute("DELETE FROM taskora.user WHERE id = 30");
    JsonNode afterDeletion = page(3005);
    assertThat(afterDeletion.get("items").get(0).get("actor")).isEqualTo(LotBCards.deletedActor());
    assertThat(afterDeletion.get("items").get(0).get("actor").has("external")).isFalse();
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.activity (id, external_actor, type, data, created_at, card_id, actor_id)"
            + " VALUES (8002, 'Trello', 'renamed', '{\"from\":\"a\",\"to\":\"b\"}', '2026-11-26 10:00:00', 3005, 1)");
    assertThat(page(3005).get("items").get(0).get("actor"))
        .isEqualTo(LotBCards.externalActor("Trello"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-004 — data relue telle qu'écrite par Symfony : imbrication, Unicode échappé, antislash, nombres, null ; type inconnu relu tel quel")
  void dataIsReadAsStored() {
    LotBCards.insertActivityLikeSymfony(
        8010,
        3005,
        "type_inconnu_de_trello",
        "{\"a\":{\"b\":[1,2.5,null,true]},\"c\":\"caf\\u00e9 \\/ \\\"q\\\" \\\\ \\ud83d\\ude00\",\"d\":\"\"}",
        1,
        "2026-11-25 10:00:00");
    JsonNode item = page(3005).get("items").get(0);
    assertThat(item.get("type").asString()).isEqualTo("type_inconnu_de_trello");
    assertThat(item.get("data"))
        .isEqualTo(
            LotBCards.tree(
                "{\"a\":{\"b\":[1,2.5,null,true]},\"c\":\"café / \\\"q\\\" \\\\ 😀\",\"d\":\"\"}"));
  }

  // ------------------------------------------------------------------ écriture : data octet par
  // octet (R5)

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — data écrite par board-service octet par octet comme json_encode de PHP : \\u00e9, \\/, \\\", \\\\, paires de substituts en minuscules, \\t ; < > & ' laissés tels quels")
  void dataIsEncodedLikePhp() {
    String title = "Thé « x » / \"q\" \\ 😀 <b> & ' \t tab \u2028 fin";
    long before = LotBCards.lastActivityId();
    assertStatus(t2.updateCard(owner(), T2Fixture.CARD_C, body("title", title)), 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.CARD_C);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(),
        "renamed",
        "{\"from\":\"Carte T2-C\",\"to\":\"Th\\u00e9 \\u00ab x \\u00bb \\/ \\\"q\\\" \\\\ \\ud83d\\ude00 <b> & ' \\t tab \\u2028 fin\"}",
        1);
    JsonNode data = page(T2Fixture.CARD_C).get("items").get(0).get("data");
    assertThat(data.get("from").asString()).isEqualTo("Carte T2-C");
    assertThat(data.get("to").asString()).as("relue sans perte").isEqualTo(title);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — étiquette au nom Unicode : label_added {name,color} encodé comme PHP (ordre des clés name puis color)")
  void labelNameIsEncodedLikePhp() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.label SET name = 'Prio / 😀 é' WHERE id = ?", T2Fixture.LABEL_PAIEMENT);
    long before = LotBCards.lastActivityId();
    assertStatus(t2.updateCard(owner(), T2Fixture.CARD_C, "{\"labelIds\":[2402]}"), 200);
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, T2Fixture.CARD_C).getFirst(),
        "label_added",
        "{\"name\":\"Prio \\/ \\ud83d\\ude00 \\u00e9\",\"color\":\"#f97316\"}",
        1);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — entrée sans donnée : data vaut exactement « [] » en base (jamais {} ni null), exposée {} par l'API")
  void entryWithoutDataIsStoredAsEmptyArray() {
    long before = LotBCards.lastActivityId();
    assertStatus(t2.updateCard(owner(), T2Fixture.CARD_C, "{\"completed\":true}"), 200);
    assertStatus(t2.updateCard(owner(), T2Fixture.CARD_C, "{\"description\":\"<p>x</p>\"}"), 200);
    assertStatus(t2.updateCard(owner(), T2Fixture.F_DUE_WINTER, "{\"dueDate\":null}"), 200);
    List<Map<String, Object>> c = LotBCards.activitiesSince(before, T2Fixture.CARD_C);
    assertThat(c)
        .extracting(e -> e.get("type") + " " + e.get("data"))
        .containsExactly("completed []", "description []");
    assertThat(LotBCards.activitiesSince(before, T2Fixture.F_DUE_WINTER).getFirst().get("data"))
        .isEqualTo("[]");
    JsonNode items = page(T2Fixture.CARD_C).get("items");
    assertThat(items.get(0).get("data")).isEqualTo(LotBCards.tree("{}"));
    assertThat(items.get(0).get("data").isObject()).isTrue();
  }

  // ------------------------------------------------------------------ SC-ACTIVITY-003 : curseur

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — 75 entrées : pages de 30, 30, 15 par curseur before = dernier id reçu, sans doublon ni trou, hasMore true, true, false")
  void cursorPagination() {
    List<Integer> all = new ArrayList<>();
    List<Boolean> hasMore = new ArrayList<>();
    List<Integer> sizes = new ArrayList<>();
    JsonNode first = page(HISTORY_75);
    JsonNode current = first;
    while (true) {
      List<Integer> ids = LotBCards.idsOf(current.get("items"));
      sizes.add(ids.size());
      hasMore.add(current.get("hasMore").asBoolean());
      all.addAll(ids);
      if (!current.get("hasMore").asBoolean()) {
        break;
      }
      current = page(HISTORY_75, "before", String.valueOf(ids.getLast()));
      assertThat(all).as("garde-fou contre une boucle infinie").hasSizeLessThanOrEqualTo(75);
    }
    assertThat(sizes).containsExactly(30, 30, 15);
    assertThat(hasMore).containsExactly(true, true, false);
    List<Integer> expected = new ArrayList<>();
    for (int id = 7175; id >= 7101; id--) {
      expected.add(id);
    }
    assertThat(all)
        .as("couverture complète, ordonnée, sans doublon")
        .containsExactlyElementsOf(expected);
    assertThat(new HashSet<>(all)).hasSize(75);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — la coupure entre deux pages tombe au milieu d'un groupe de trois entrées de la même seconde : départage par id, rien d'oublié ni répété")
  void pageBreakInsideASameSecondGroup() {
    JsonNode p1 = page(HISTORY_75);
    List<Integer> ids1 = LotBCards.idsOf(p1.get("items"));
    JsonNode last = p1.get("items").get(29);
    JsonNode p2 = page(HISTORY_75, "before", String.valueOf(ids1.getLast()));
    JsonNode firstOfSecond = p2.get("items").get(0);
    assertThat(ids1.getLast()).isEqualTo(7146);
    assertThat(firstOfSecond.get("id").asInt()).isEqualTo(7145);
    assertThat(firstOfSecond.get("createdAt"))
        .as("même seconde des deux côtés de la coupure")
        .isEqualTo(last.get("createdAt"));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — curseur sur la carte riche, une entrée par page : les 12 entrées dans l'ordre exact (cinq de la même seconde), hasMore vrai jusqu'à la dernière")
  void oneByOneWalk() {
    List<Integer> seen = new ArrayList<>();
    JsonNode current = page(RICH, "limit", "1");
    for (int i = 0; i < 12; i++) {
      assertThat(current.get("items")).hasSize(1);
      seen.add(current.get("items").get(0).get("id").asInt());
      assertThat(current.get("hasMore").asBoolean()).as("page %d", i + 1).isEqualTo(i < 11);
      if (i < 11) {
        current = page(RICH, "limit", "1", "before", String.valueOf(seen.getLast()));
      }
    }
    assertThat(seen).containsExactlyElementsOf(T2Fixture.DETAIL_ACTIVITY_ORDER);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — limit : 0 et négatif → 1, 1000 → 100, défaut 30 ; hasMore faux quand tout tient exactement")
  void limitBounds() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.activity (type, data, created_at, card_id, actor_id)"
            + " WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < 120)"
            + " SELECT 'priority', '{\"to\":\"low\"}', TIMESTAMPADD(SECOND, k, '2026-11-01 00:00:00'), 3005, 1 FROM s");
    assertThat(page(3005, "limit", "0").get("items")).hasSize(1);
    assertThat(page(3005, "limit", "-5").get("items")).hasSize(1);
    JsonNode max = page(3005, "limit", "1000");
    assertThat(max.get("items")).hasSize(100);
    assertThat(max.get("hasMore").asBoolean()).isTrue();
    assertThat(page(3005, "limit", "100").get("items")).hasSize(100);
    assertThat(page(3005).get("items")).as("défaut 30").hasSize(30);
    JsonNode exact = page(3005, "limit", "100");
    JsonNode rest =
        page(
            3005,
            "limit",
            "100",
            "before",
            String.valueOf(exact.get("items").get(99).get("id").asInt()));
    assertThat(rest.get("items")).hasSize(20);
    assertThat(rest.get("hasMore").asBoolean()).isFalse();
    assertThat(page(HISTORY_75, "limit", "75").get("hasMore").asBoolean())
        .as("75 sur 75")
        .isFalse();
    assertThat(page(HISTORY_75, "limit", "74").get("hasMore").asBoolean()).as("74 sur 75").isTrue();
    assertThat(page(RICH, "limit", "12").get("hasMore").asBoolean()).isFalse();
    assertThat(page(RICH, "limit", "11").get("hasMore").asBoolean()).isTrue();
  }

  @ParameterizedTest(name = "before = {0}")
  @ValueSource(strings = {"0", "-1", "99999", "7013", "7101", "7175"})
  @DisplayName(
      "SC-ACTIVITY-003 — before absent, 0, négatif, inexistant ou d'une autre carte (même tableau ou autre tableau) : première page, aucune fuite de l'autre carte")
  void foreignOrUnknownCursorMeansFirstPage(String before) {
    JsonNode firstPage = page(RICH);
    JsonNode withCursor = page(RICH, "before", before);
    assertThat(withCursor).isEqualTo(firstPage);
    assertThat(LotBCards.idsOf(withCursor.get("items"))).doesNotContain(7013, 7101, 7175);
  }

  static Stream<Arguments> malformedQueries() {
    return Stream.of(
        Arguments.of("limit=abc", SymfonyQueryErrors.notInt("limit")),
        Arguments.of("before=abc", SymfonyQueryErrors.notInt("before")),
        Arguments.of("limit=1.5", SymfonyQueryErrors.notInt("limit")),
        Arguments.of("before=1.5", SymfonyQueryErrors.notInt("before")),
        Arguments.of("limit=", SymfonyQueryErrors.notInt("limit")),
        Arguments.of("before=", SymfonyQueryErrors.notInt("before")),
        Arguments.of("limit[]=1", SymfonyQueryErrors.arrayGiven("limit")),
        Arguments.of("before[]=7001", SymfonyQueryErrors.arrayGiven("before")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("malformedQueries")
  @DisplayName(
      "SC-ACTIVITY-003 — paramètre mal formé (non entier, vide, tableau) : 400 et message exact de Symfony 8.1 (QueryInvalid révisé, B2), jamais 500")
  void malformedQuery(String pair, String message) {
    Response r =
        send("GET", owner(), "/api/cards/3001/activity?" + pair.replace("[]", "%5B%5D"), null);
    assertError(r, 400, message);
  }

  // ------------------------------------------------------------------ SC-ACTIVITY-008 : deux
  // backends, même seconde

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — entrées de board-service et de Symfony dans la même seconde : ordre (createdAt, id) décroissants, curseur before sans doublon ni trou, mêmes data")
  void mixedBackendsSameSecond() {
    int card = T2Fixture.CARD_C;
    LotBCards.insertActivityLikeSymfony(
        7900, card, "attachment", "{\"name\":\"a.pdf\"}", 1, LotBCards.NOW_PARIS);
    assertStatus(t2.updateCard(owner(), card, body("title", "Titre mêlé")), 200);
    LotBCards.insertActivityLikeSymfony(
        8000, card, "attachment", "{\"name\":\"b.pdf\"}", 3, LotBCards.NOW_PARIS);
    assertStatus(t2.updateCard(owner(), card, body("priority", "high")), 200);
    LotBCards.insertActivityLikeSymfony(
        7000, card, "created", "{\"list\":\"À faire\"}", 1, "2026-11-27 10:59:59");

    JsonNode all = page(card);
    List<String> types = new ArrayList<>();
    all.get("items").forEach(i -> types.add(i.get("type").asString()));
    assertThat(types).containsExactly("priority", "attachment", "renamed", "attachment", "created");
    List<Integer> ids = LotBCards.idsOf(all.get("items"));
    assertThat(ids.get(1)).isEqualTo(8000);
    assertThat(ids.get(3)).isEqualTo(7900);
    assertThat(ids.getFirst()).as("écrit par board-service après 8000").isGreaterThan(8000);
    assertThat(ids.get(2))
        .as("écrit par board-service après 7900")
        .isGreaterThan(7900)
        .isLessThan(8000);
    assertThat(all.get("items").get(1).get("data"))
        .isEqualTo(LotBCards.tree("{\"name\":\"b.pdf\"}"));
    assertThat(all.get("items").get(1).get("actor")).isEqualTo(LotBCards.user(3));

    List<Integer> walked = new ArrayList<>();
    JsonNode current = page(card, "limit", "2");
    while (true) {
      walked.addAll(LotBCards.idsOf(current.get("items")));
      if (!current.get("hasMore").asBoolean()) {
        break;
      }
      current = page(card, "limit", "2", "before", String.valueOf(walked.getLast()));
    }
    assertThat(walked).as("aucun doublon, aucun trou").containsExactlyElementsOf(ids);
    Set<Integer> distinct = new HashSet<>(walked);
    assertThat(distinct).hasSize(5);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — écriture de Symfony après l'ouverture de la fiche (pièce jointe) : l'entrée apparaît dès la page suivante, en tête")
  void symfonyEntryIsVisibleImmediately() {
    JsonNode before = page(RICH);
    LotBCards.insertActivityLikeSymfony(
        9000, RICH, "attachment", "{\"name\":\"nouveau.pdf\"}", 1, LotBCards.NOW_PARIS);
    JsonNode after = page(RICH);
    assertThat(after.get("items").get(0).get("id").asInt()).isEqualTo(9000);
    assertThat(after.get("items")).hasSize(before.get("items").size() + 1);
  }

  // ------------------------------------------------------------------ accès

  @Test
  @DisplayName(
      "SC-ACTIVITY-007 — non-membre, carte d'un autre tableau, inexistante : 404 indiscernables, aucune entrée ; carte dans la corbeille : 404 corbeille")
  void accessRules() {
    Response outsider = t2.activity(nonMember(), RICH);
    assertError(outsider, 404, "Ressource introuvable.");
    assertIndistinguishable(outsider, t2.activity(nonMember(), 99999), "non-membre / inexistante");
    assertThat(outsider.asString()).doesNotContain("Carte").doesNotContain("created");
    assertError(t2.activity(owner(), T2Fixture.CARD_B_1), 404, "Ressource introuvable.");
    assertError(
        t2.activity(owner(), T2Fixture.CARD_TRASHED), 404, "Cet élément est dans la corbeille.");
    assertError(t2.activity(owner(), "abc"), 404, "Ressource introuvable.");
    assertError(t2.activity(owner(), "99999999999"), 404, "Ressource introuvable.");
    assertAuthError(t2.activity(null, RICH), "JWT Token not found");
  }

  @Test
  @DisplayName("SC-ACTIVITY-001 — carte archivée : historique lisible (200), vide si aucune entrée")
  void archivedCardHistoryIsReadable() {
    JsonNode page = page(T2Fixture.CARD_ARCHIVED_1);
    assertThat(page.get("items")).isEmpty();
    assertThat(page.get("hasMore").asBoolean()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — before d'une autre carte ne fuit rien : IDOR du curseur, y compris vers un autre tableau")
  void cursorOfAnotherBoardLeaksNothing() {
    Response r =
        t2.activity(
            owner(), RICH, params("before", String.valueOf(T2Fixture.ACTIVITY_OTHER_BOARD)));
    assertStatus(r, 200);
    assertThat(LotBCards.idsOf(json(r).get("items")))
        .containsExactlyElementsOf(T2Fixture.DETAIL_ACTIVITY_ORDER);
    assertThat(r.asString()).doesNotContain("Liste B ouverte");
  }

  // ------------------------------------------------------------------ B-ADR-8 : requêtes

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — nombre de requêtes SQL constant et borné (≤ 5 avec la résolution du jeton), indépendant du nombre d'entrées, avec ou sans curseur")
  void queryCountIsConstant() {
    SqlCounter.reset();
    assertStatus(t2.activity(owner(), RICH), 200);
    int small = SqlCounter.count();
    SqlCounter.reset();
    assertStatus(t2.activity(owner(), HISTORY_75), 200);
    int large = SqlCounter.count();
    SqlCounter.reset();
    assertStatus(t2.activity(owner(), HISTORY_75, params("before", "7146", "limit", "100")), 200);
    int cursor = SqlCounter.count();
    assertThat(large).isEqualTo(small);
    assertThat(cursor).isEqualTo(small);
    assertThat(small).as("borne du contrat (x-sql-queries.total)").isLessThanOrEqualTo(5);
  }
}

package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-ACTIVITY-008 — historique mêlé des deux backends : une carte importée par Symfony (acteur
 * externe « Trello Externe »), puis modifiée par board-service (titre, priorité) et par Symfony
 * (pièce jointe, achèvement) en même temps, jusqu'à obtenir des entrées dans la même seconde. Les
 * deux amonts lisent la même liste : ordre {@code createdAt} décroissant puis {@code id}
 * décroissant, mêmes {@code data} (clés, valeurs et ordre, y compris les caractères encodés à la
 * manière de PHP : accents, {@code /}, guillemets, emoji, R5), mêmes acteurs et dates ; la
 * pagination par curseur {@code before} ne répète ni ne perd aucune entrée.
 *
 * <p>Non joué ici : l'acteur supprimé ({@code actor_id} NULL sans acteur externe) ne peut pas être
 * produit par l'API (aucune suppression de compte) ; il est couvert par {@code CardActivityIT}
 * (fixture {@code ACTIVITY_DELETED_ACTOR}). Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class MixedActivityCompatTest {
  private static final int MAX_ROUNDS = 15;
  private static final int MIN_ROUNDS = 3;
  private static final String EXTERNAL = "Trello Externe";

  static Account alice;
  static int card;
  static int otherCard;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Historique");
    int board =
        T2Compat.importTrello(
            alice, T2Compat.trelloExport("Historique mêlé " + System.nanoTime(), 10, EXTERNAL));
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    JsonNode cards = json(send(SYMFONY, alice, "GET", "/api/lists/" + list + "/cards", null));
    for (JsonNode c : cards.get("items")) {
      if ("Importée numérotée".equals(c.get("title").asString())) {
        card = c.get("id").asInt();
      }
    }
    assertThat(card).as("carte importée").isPositive();
    otherCard = T2Compat.createCard(SYMFONY, alice, list, "Autre carte").get("id").asInt();
    T2Compat.patchCard(BOARD, alice, otherCard, "{\"title\":\"Autre carte renommée\"}");
    mixWritesUntilSameSecond();
  }

  private static Callable<Integer> patch(String base, String body) {
    return () -> send(base, alice, "PATCH", "/api/cards/" + card, body).statusCode();
  }

  private static Callable<Integer> attach(int round) {
    return () ->
        CompatStack.as(SYMFONY, alice)
            .multiPart(
                "file",
                "fichier-" + round + ".pdf",
                ("%PDF-1.4 " + round).getBytes(StandardCharsets.UTF_8),
                "application/pdf")
            .post("/api/cards/" + card + "/attachments")
            .statusCode();
  }

  /** Écritures simultanées des deux backends jusqu'à ce que deux entrées partagent une seconde. */
  private static void mixWritesUntilSameSecond() {
    String[] priorities = {"low", "high", "medium", "urgent", "none"};
    for (int round = 1; round <= MAX_ROUNDS; round++) {
      String title = "Titre é/à \\\"q\\\" 😀 \\\\ " + round;
      List<Callable<Integer>> tasks = new ArrayList<>();
      tasks.add(patch(BOARD, "{\"title\":\"" + title + "\"}"));
      tasks.add(attach(round));
      tasks.add(patch(BOARD, "{\"priority\":\"" + priorities[round % priorities.length] + "\"}"));
      tasks.add(patch(SYMFONY, "{\"completed\":" + (round % 2 == 1) + "}"));
      List<Integer> statuses = T2Compat.parallel(tasks);
      assertThat(statuses).as("tour %d : aucun 5xx", round).allMatch(s -> s < 400);
      if (round >= MIN_ROUNDS && sameSecondPairs(fullHistory(SYMFONY)) > 0) {
        return;
      }
    }
    assertThat(sameSecondPairs(fullHistory(SYMFONY)))
        .as("aucune paire d'entrées dans la même seconde après %d tours", MAX_ROUNDS)
        .isPositive();
  }

  private static JsonNode fullHistory(String base) {
    Response r = send(base, alice, "GET", "/api/cards/" + card + "/activity?limit=100", null);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    return json(r);
  }

  private static long sameSecondPairs(JsonNode page) {
    Set<String> seen = new HashSet<>();
    long pairs = 0;
    for (JsonNode item : page.get("items")) {
      if (!seen.add(item.get("createdAt").asString())) {
        pairs++;
      }
    }
    return pairs;
  }

  private static List<JsonNode> items(JsonNode page) {
    List<JsonNode> out = new ArrayList<>();
    page.get("items").forEach(out::add);
    return out;
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — entrées des deux backends dans la même seconde : listes identiques sur les deux amonts, ordre createdAt décroissant puis id décroissant, mêmes data, acteurs et dates")
  void sameListOnBothUpstreams() {
    JsonNode viaSymfony = fullHistory(SYMFONY);
    JsonNode viaBoard = fullHistory(BOARD);
    assertThat(viaBoard).isEqualTo(viaSymfony);
    assertThat(sameSecondPairs(viaBoard)).as("entrées dans la même seconde").isPositive();

    List<JsonNode> items = items(viaBoard);
    assertThat(items)
        .as("tri createdAt DESC puis id DESC")
        .isSortedAccordingTo(
            Comparator.<JsonNode, String>comparing(i -> i.get("createdAt").asString())
                .thenComparing(i -> i.get("id").asInt())
                .reversed());
    assertThat(items.stream().map(i -> i.get("id").asInt()).distinct().count())
        .as("aucun doublon")
        .isEqualTo(items.size());
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — data identique octet par octet (clés, valeurs, ordre) des deux côtés, caractères encodés à la manière de PHP relus à l'identique (accents, /, guillemets, antislash, emoji)")
  void dataIsIdenticalByteForByte() {
    List<JsonNode> viaSymfony = items(fullHistory(SYMFONY));
    List<JsonNode> viaBoard = items(fullHistory(BOARD));
    assertThat(viaBoard).hasSameSizeAs(viaSymfony);
    boolean sawSpecialTitle = false;
    for (int i = 0; i < viaSymfony.size(); i++) {
      assertThat(viaBoard.get(i).get("data").toString())
          .as(
              "data de l'entrée %d (%s)",
              viaSymfony.get(i).get("id").asInt(), viaSymfony.get(i).get("type").asString())
          .isEqualTo(viaSymfony.get(i).get("data").toString());
      if ("renamed".equals(viaBoard.get(i).get("type").asString())) {
        String to = viaBoard.get(i).get("data").get("to").asString();
        sawSpecialTitle |= to.contains("é/à") && to.contains("😀") && to.contains("\"q\"");
      }
    }
    assertThat(sawSpecialTitle).as("un renommage porte les caractères spéciaux").isTrue();
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — acteur externe (import Trello) : {id:0, name, email:\"\", avatarColor, external:true}, identique des deux côtés ; entrées de board-service et de Symfony attribuées à Alice")
  void externalAndUserActors() {
    JsonNode viaBoard = fullHistory(BOARD);
    JsonNode external = null;
    int byAlice = 0;
    for (JsonNode item : viaBoard.get("items")) {
      JsonNode actor = item.get("actor");
      if (actor.has("external") && actor.get("external").asBoolean()) {
        external = actor;
      } else if (actor.get("id").asInt() == alice.id()) {
        byAlice++;
      }
    }
    assertThat(external).as("entrée de l'acteur externe").isNotNull();
    assertThat(external.get("id").asInt()).isZero();
    assertThat(external.get("name").asString()).isEqualTo(EXTERNAL);
    assertThat(external.get("email").asString()).isEmpty();
    assertThat(byAlice).as("entrées des deux backends").isGreaterThanOrEqualTo(MIN_ROUNDS * 3);
    assertThat(viaBoard).isEqualTo(fullHistory(SYMFONY));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — curseur before sur des entrées des deux origines et de la même seconde : pages identiques sur les deux amonts, sans doublon ni trou, union = liste complète")
  void beforeCursorHasNoDuplicateAndNoGap() {
    List<Integer> full = items(fullHistory(BOARD)).stream().map(i -> i.get("id").asInt()).toList();
    for (int limit : new int[] {1, 2, 3, 5, 7}) {
      List<Integer> walkedBySymfony = walk(SYMFONY, limit);
      List<Integer> walkedByBoard = walk(BOARD, limit);
      assertThat(walkedByBoard).as("limit=%d : board-service", limit).isEqualTo(walkedBySymfony);
      assertThat(walkedByBoard).as("limit=%d : sans doublon ni trou", limit).isEqualTo(full);
    }
  }

  /** Parcourt l'historique par pages de {@code limit} avec le curseur {@code before}. */
  private static List<Integer> walk(String base, int limit) {
    List<Integer> ids = new ArrayList<>();
    String before = "";
    for (int guard = 0; guard < 200; guard++) {
      Response r =
          send(
              base, alice, "GET", "/api/cards/" + card + "/activity?limit=" + limit + before, null);
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
      JsonNode page = json(r);
      page.get("items").forEach(i -> ids.add(i.get("id").asInt()));
      if (!page.get("hasMore").asBoolean()) {
        return ids;
      }
      assertThat(page.get("items")).as("une page pleine quand hasMore").hasSize(limit);
      before = "&before=" + ids.getLast();
    }
    throw new AssertionError("le curseur ne progresse pas");
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — curseur before absent, 0, inexistant ou d'une autre carte : on repart du début, comme Symfony")
  void unknownCursorStartsFromTheBeginning() {
    JsonNode otherActivity =
        json(send(SYMFONY, alice, "GET", "/api/cards/" + otherCard + "/activity", null));
    int foreignEntry = otherActivity.get("items").get(0).get("id").asInt();
    for (String before :
        new String[] {"", "&before=0", "&before=999999999", "&before=" + foreignEntry}) {
      T2Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity?limit=4" + before, null);
    }
  }

  // ====================================================================== T3

  /** Même suite d'écritures T3 sur une carte, par un amont (checklist puis valeurs). */
  private static void t3Writes(String base, int t3Card, int[] fields) {
    String add = "/api/cards/" + t3Card + "/checklist";
    Response first = send(base, alice, "POST", add, T3Compat.body("content", "Café / 😀 \"q\""));
    assertThat(first.statusCode()).as("%s : %s", base, first.asString()).isEqualTo(201);
    int one = json(first).get("id").asInt();
    Response second = send(base, alice, "POST", add, T3Compat.body("content", "Deux"));
    assertThat(second.statusCode()).isEqualTo(201);
    int two = json(second).get("id").asInt();
    List<String[]> writes =
        List.of(
            new String[] {
              "PATCH", "/api/checklist/" + one, "{\"done\":true,\"content\":\"Renommé é\"}"
            },
            new String[] {"PATCH", "/api/checklist/" + one, "{\"done\":false}"},
            new String[] {"DELETE", "/api/checklist/" + two, null},
            new String[] {
              "PUT",
              "/api/cards/" + t3Card + "/custom-fields/" + fields[0],
              T3Compat.body("value", "Texte / é 😀 \\ \"x\"")
            },
            new String[] {
              "PUT", "/api/cards/" + t3Card + "/custom-fields/" + fields[1], "{\"value\":\"1e3\"}"
            },
            new String[] {
              "PUT", "/api/cards/" + t3Card + "/custom-fields/" + fields[1], "{\"value\":0.1}"
            },
            new String[] {
              "PUT", "/api/cards/" + t3Card + "/custom-fields/" + fields[2], "{\"value\":\"rég\"}"
            },
            new String[] {
              "PUT",
              "/api/cards/" + t3Card + "/custom-fields/" + fields[3],
              "{\"value\":\"2026-12-01\"}"
            },
            new String[] {
              "PUT", "/api/cards/" + t3Card + "/custom-fields/" + fields[4], "{\"value\":true}"
            },
            new String[] {
              "PUT",
              "/api/cards/" + t3Card + "/custom-fields/" + fields[5],
              "{\"value\":\"https://exemple.fr/a?b=1\"}"
            },
            new String[] {
              "PUT", "/api/cards/" + t3Card + "/custom-fields/" + fields[0], "{\"value\":null}"
            });
    for (String[] w : writes) {
      Response r = send(base, alice, w[0], w[1], w[2]);
      assertThat(r.statusCode())
          .as("%s %s %s : %s", base, w[0], w[1], r.asString())
          .isLessThan(300);
    }
  }

  /**
   * Entrées checklist_* et field_* d'une carte, de la plus ancienne à la plus récente : « type data
   * ».
   */
  private static List<String> t3Entries(String reader, int t3Card) {
    JsonNode page =
        json(send(reader, alice, "GET", "/api/cards/" + t3Card + "/activity?limit=100", null));
    List<JsonNode> items = new ArrayList<>(items(page));
    items.sort(Comparator.comparingInt(i -> i.get("id").asInt()));
    List<String> out = new ArrayList<>();
    for (JsonNode i : items) {
      String type = i.get("type").asString();
      if (type.startsWith("checklist_") || type.startsWith("field_")) {
        out.add(type + " " + i.get("data").toString());
      }
    }
    return out;
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-ACTIVITY-008 (T3) — mêmes écritures de checklist et de valeurs (non ASCII, « / »,"
          + " guillemets, emoji, nombres, option, date, case, URL, effacement) sur une carte par"
          + " Symfony et sur sa jumelle par board-service : data des entrées checklist_* et field_*"
          + " identiques octet pour octet, lues par les deux amonts")
  void t3ChecklistAndFieldDataIdentical() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Historique T3 " + System.nanoTime());
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    int bySymfony = T2Compat.createCard(SYMFONY, alice, list, "S").get("id").asInt();
    int byBoard = T2Compat.createCard(SYMFONY, alice, list, "B").get("id").asInt();
    String[] bodies = {
      "{\"name\":\"Notes / é\"}",
      "{\"name\":\"Nombre\",\"type\":\"number\"}",
      "{\"name\":\"Région\",\"type\":\"select\",\"options\":[{\"id\":\"rég\",\"label\":\"Île-de-France / 漢\"}]}",
      "{\"name\":\"Échéance\",\"type\":\"date\"}",
      "{\"name\":\"Validé\",\"type\":\"checkbox\"}",
      "{\"name\":\"Lien\",\"type\":\"url\"}"
    };
    int[] fields = new int[bodies.length];
    for (int i = 0; i < bodies.length; i++) {
      fields[i] = T3Compat.createField(SYMFONY, alice, board, bodies[i]).get("id").asInt();
    }
    t3Writes(SYMFONY, bySymfony, fields);
    t3Writes(BOARD, byBoard, fields);
    List<String> expected = t3Entries(SYMFONY, bySymfony);
    // 2 checklist_added, checklist_done, checklist_undone, checklist_removed, 7 field_set,
    // field_cleared.
    assertThat(expected).hasSize(13);
    for (String reader : new String[] {SYMFONY, BOARD}) {
      assertThat(t3Entries(reader, byBoard))
          .as("entrées écrites par board-service, lues par %s", reader)
          .containsExactlyElementsOf(expected);
      assertThat(t3Entries(reader, bySymfony))
          .as("entrées écrites par Symfony, lues par %s", reader)
          .containsExactlyElementsOf(expected);
    }
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 — limite de page : limit borné à [1, 100], mêmes pages des deux côtés")
  void limitBounds() {
    for (String limit : new String[] {"0", "-5", "1", "100", "500"}) {
      T2Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity?limit=" + limit, null);
    }
  }
}

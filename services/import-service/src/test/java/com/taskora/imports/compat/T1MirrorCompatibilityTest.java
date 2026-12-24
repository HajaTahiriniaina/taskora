package com.taskora.imports.compat;

import static com.taskora.imports.compat.ImportCompatStack.BOARD;
import static com.taskora.imports.compat.ImportCompatStack.IMPORT;
import static com.taskora.imports.compat.ImportCompatStack.JSON;
import static com.taskora.imports.compat.ImportCompatStack.SYMFONY;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.compat.BoardSnapshot.Window;
import com.taskora.imports.compat.ImportCompatStack.Account;
import com.taskora.imports.compat.T1MirrorSeed.Case;
import com.taskora.imports.compat.T1MirrorSeed.Route;
import com.taskora.imports.compat.T1MirrorSeed.Twins;
import io.restassured.response.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-IMPORT-019 et SC-IMPORT-046 (critiques) — miroir de l'import : Symfony ({@code api:80}) contre
 * import-service ({@code import:8080}), appelés directement par des comptes jumeaux, sur la même
 * base jetable (passe A de {@code import-compat-t1}).
 */
@Tag("compat")
class T1MirrorCompatibilityTest {
  private static Twins twins;

  @BeforeAll
  static void seedStack() {
    twins = T1MirrorSeed.seed();
  }

  static Stream<Case> compared() {
    return T1MirrorSeed.corpus().stream().filter(Case::compared);
  }

  static Stream<Case> divergent() {
    return T1MirrorSeed.corpus().stream().filter(c -> !c.compared());
  }

  /** Réponse d'un amont et ce qu'elle a écrit. */
  private record Effect(Response response, long created, Window window, Account importer) {
    JsonNode body() {
      return JSON.readTree(response.asString());
    }

    long boardId() {
      return body().get("boardId").asLong();
    }

    BoardSnapshot snapshot(Map<Long, String> aliases) {
      return BoardSnapshot.read(boardId(), importer, window, aliases);
    }

    BoardSnapshot snapshot() {
      return snapshot(Map.of());
    }
  }

  private static Effect play(String base, Account account, Case c) {
    long before = ImportCompatStack.ownedBoards(account);
    Instant start = Instant.now();
    Response r =
        switch (c.route()) {
          case IMPORT -> ImportCompatStack.importExport(base, account, c.body().get());
          case NO_FILE ->
              ImportCompatStack.as(base, account)
                  .multiPart("autre", "export.json", c.body().get(), "application/json")
                  .post("/api/import/trello");
          case CHECK ->
              ImportCompatStack.as(base, account)
                  .contentType("application/json")
                  .body(c.body().get())
                  .post("/api/import/trello/check");
        };
    Window window = Window.around(start, Instant.now());
    return new Effect(r, ImportCompatStack.ownedBoards(account) - before, window, account);
  }

  private static void assertStatus(String who, Case c, Effect effect, int status) {
    String body = effect.response().asString();
    assertThat(effect.response().statusCode())
        .as("%s, %s : statut ; corps %.500s", c, who, body)
        .isEqualTo(status);
    assertThat(effect.created())
        .as("%s, %s : tableaux créés", c, who)
        .isEqualTo(status == 201 ? 1 : 0);
  }

  private static void assertNoDifference(String what, JsonNode symfony, JsonNode service) {
    assertThat(BoardSnapshot.firstDifference(what, symfony, service))
        .as("Symfony contre import-service")
        .isNull();
  }

  private static void assertSameReport(Case c, JsonNode symfony, JsonNode service) {
    assertNoDifference(c.label() + " : rapport", symfony.get("report"), service.get("report"));
    assertThat(service.get("report").propertyNames())
        .as("%s : ordre des clés du rapport", c)
        .containsExactlyElementsOf(symfony.get("report").propertyNames());
    assertThat(service.propertyNames()).containsExactlyElementsOf(symfony.propertyNames());
  }

  private static void assertSameBoard(Case c, BoardSnapshot symfony, BoardSnapshot service) {
    assertNoDifference(c.label() + " : tables", symfony.tables(), service.tables());
    assertNoDifference(c.label() + " : GET", symfony.reads(), service.reads());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("compared")
  @DisplayName("SC-IMPORT-019 mêmes statut, rapport, tables et lectures GET que Symfony")
  void same(Case c) {
    Effect symfony = play(SYMFONY, twins.symfony(), c);
    Effect service = play(IMPORT, twins.service(), c);

    assertStatus("Symfony", c, symfony, c.symfony());
    assertStatus("import-service", c, service, c.service());
    if (c.service() != 201) {
      assertNoDifference(c.label() + " : corps", symfony.body(), service.body());
      assertThat(service.body().path("error").asString()).isEqualTo(c.error());
      return;
    }
    assertSameReport(c, symfony.body(), service.body());
    assertSameBoard(c, symfony.snapshot(), service.snapshot());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("divergent")
  @DisplayName("SC-IMPORT-019 divergences nommées : EI2, EI3, ID1, ID3 à ID7")
  void namedDivergence(Case c) {
    Twins accounts = "ID1".equals(c.divergence()) ? T1MirrorSeed.homonymTwins() : twins;
    Effect symfony = play(SYMFONY, accounts.symfony(), c);
    Effect service = play(IMPORT, accounts.service(), c);

    assertStatus("Symfony (" + c.divergence() + ")", c, symfony, c.symfony());
    assertStatus("import-service (" + c.divergence() + ")", c, service, c.service());
    if (c.route() == Route.CHECK) {
      assertThat(symfony.body().path("error").asString()).isNotEqualTo(c.error());
    }
    if (c.error() != null) {
      assertThat(service.body().path("error").asString()).isEqualTo(c.error());
      return;
    }
    switch (c.divergence()) {
      case "EI3" -> numbersStayUnique(service);
      case "ID7" -> positionsSorted(c, symfony, service);
      case "ID1" -> highestHomonymWins(c, accounts, symfony, service);
      default -> throw new IllegalStateException("Divergence sans contrôle : " + c.divergence());
    }
  }

  private static void numbersStayUnique(Effect service) {
    assertThat(cardNumbers(service.boardId())).containsExactly(3L, 7L, 8L);
    assertThat(service.body().get("report").get("nextCardNumber").asLong()).isEqualTo(9);
  }

  private static List<String> titlesByPosition(long boardId) {
    return ImportCompatStack.rows(
            "SELECT title FROM card WHERE board_id = ? ORDER BY position", boardId)
        .stream()
        .map(r -> r.get("title"))
        .toList();
  }

  /** ID7 : seul l'ordre de deux cartes change. */
  private static void positionsSorted(Case c, Effect symfony, Effect service) {
    assertSameReport(c, symfony.body(), service.body());
    assertThat(titlesByPosition(symfony.boardId())).containsExactly("A", "B");
    assertThat(titlesByPosition(service.boardId())).containsExactly("B", "A");
  }

  /** ID1 : import-service prend le plus grand id ; Symfony l'un des deux, sans autre écart. */
  private static void highestHomonymWins(Case c, Twins accounts, Effect symfony, Effect service) {
    assertSameReport(c, symfony.body(), service.body());
    List<Long> bobs = accounts.neighbours().stream().map(Account::id).sorted().toList();
    long chosen = assignee(service.boardId());
    long other = assignee(symfony.boardId());
    assertThat(chosen).isEqualTo(bobs.getLast());
    assertThat(bobs).contains(other);
    BoardSnapshot s = symfony.snapshot(Map.of(other, "bob"));
    BoardSnapshot i = service.snapshot(Map.of(chosen, "bob"));
    assertNoDifference(c.label() + " : tables", s.tables(), i.tables());
    if (chosen == other) {
      assertNoDifference(c.label() + " : GET", s.reads(), i.reads());
    }
  }

  private static long assignee(long boardId) {
    return ImportCompatStack.count(
        "SELECT a.user_id FROM card_assignee a JOIN card c ON c.id = a.card_id"
            + " WHERE c.board_id = ?",
        boardId);
  }

  private static List<Long> cardNumbers(long boardId) {
    return ImportCompatStack.rows(
            "SELECT number FROM card WHERE board_id = ? ORDER BY number", boardId)
        .stream()
        .map(r -> Long.parseLong(r.get("number")))
        .toList();
  }

  private static Response createCard(String base, Account account, long listId, String title) {
    return ImportCompatStack.as(base, account)
        .contentType("application/json")
        .body(JSON.writeValueAsString(JSON.createObjectNode().put("title", title)))
        .post("/api/lists/" + listId + "/cards");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-046 après import : 10 créations parallèles par board puis une par Symfony,"
          + " numéros 250 à 260 sans doublon, card_seq suit")
  void numberingAfterImport() throws Exception {
    Account account = twins.service();
    Response imported =
        ImportCompatStack.importExport(IMPORT, account, T1MirrorSeed.resource("numbering-248"));
    assertThat(imported.statusCode()).as(imported.asString()).isEqualTo(201);
    ObjectNode body = (ObjectNode) JSON.readTree(imported.asString());
    long boardId = body.get("boardId").asLong();
    assertThat(body.get("report").get("nextCardNumber").asLong()).isEqualTo(250);
    long listId = ImportCompatStack.count("SELECT id FROM board_list WHERE board_id = ?", boardId);

    List<Response> created = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
      List<CompletableFuture<Response>> futures =
          IntStream.range(0, 10)
              .mapToObj(i ->
                  CompletableFuture.supplyAsync(
                      () -> createCard(BOARD, account, listId, "Par board " + i), pool))
              .toList();
      for (CompletableFuture<Response> future : futures) {
        created.add(future.get());
      }
    }
    assertThat(created).allSatisfy(r -> assertThat(r.statusCode()).as(r.asString()).isEqualTo(201));
    Response bySymfony = createCard(SYMFONY, account, listId, "Par Symfony");
    assertThat(bySymfony.statusCode()).as(bySymfony.asString()).isEqualTo(201);
    assertThat(JSON.readTree(bySymfony.asString()).get("number").asLong()).isEqualTo(260);

    List<Long> numbers = cardNumbers(boardId);
    assertThat(numbers).doesNotHaveDuplicates();
    assertThat(numbers.stream().filter(n -> n >= 250))
        .containsExactlyElementsOf(LongStream.rangeClosed(250, 260).boxed().toList());
    assertThat(ImportCompatStack.count("SELECT card_seq FROM board WHERE id = ?", boardId))
        .isEqualTo(260);
  }
}

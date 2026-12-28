package com.taskora.imports.api;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.taskora.imports.support.SymfonySource.extract;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.SymfonySource;
import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-066 (critique), côté service : l'état lu est celui que calculerait Symfony sur la même
 * base, et chaque route d'import tombe dans le motif de sa seule tranche. Le routage nginx lui-même
 * relève de {@code compat} et de la répétition.
 */
class TrelloRoutingStateIT extends TransferTestBase {
  private static final Path CONTRACT = Path.of("../../docs/contracts/openapi/import-service.yaml");

  // ------------------------------------------------------------------ état selon Symfony

  /** {@code TrelloImportFileRepository::stats}, requête et clés tirées du PHP. */
  private static Map<String, Object> symfonyStats() {
    String repository = SymfonySource.read("Repository/TrelloImportFileRepository.php");
    String sql =
        extract(repository, "function stats\\(.*?fetchAllAssociative\\(\\s*'([^']+)'")
            .replace("FROM trello_import_file", "FROM taskora.trello_import_file");
    Map<String, Object> out = new LinkedHashMap<>();
    Matcher keys =
        Pattern.compile("'(\\w+)' => 0").matcher(extract(repository, "\\$out = \\[([^\\]]+)\\];"));
    while (keys.find()) {
      out.put(keys.group(1), 0L);
    }
    String pending =
        extract(SymfonySource.read("Entity/TrelloImportFile.php"), "const PENDING = '([a-z]+)';");
    for (Map<String, Object> row : ImportDatabase.query(sql, BOARD_ID)) {
      String status = row.get("status").toString();
      long n = ((Number) row.get("n")).longValue();
      out.put(status, n);
      out.put("total", (long) out.get("total") + n);
      if (pending.equals(status)) {
        out.put("pendingBytes", ((Number) row.get("b")).longValue());
      }
    }
    return out;
  }

  /** {@code failures} du contrôleur : critère, ordre et borne du dépôt, clés du contrôleur. */
  private static List<Map<String, Object>> symfonyFailures() {
    String repository = SymfonySource.read("Repository/TrelloImportFileRepository.php");
    String limit =
        extract(
            repository,
            "function failures\\(.*?'status' => TrelloImportFile::FAILED\\], \\['id' => 'ASC'\\],"
                + " (\\d+)\\)");
    String failed =
        extract(SymfonySource.read("Entity/TrelloImportFile.php"), "const FAILED = '([a-z]+)';");
    String shape =
        extract(
            SymfonySource.read("Controller/TrelloFilesController.php"),
            "'failures' => array_map\\(fn \\(TrelloImportFile \\$f\\) => \\[(.*?)\\],"
                + " \\$files->failures");
    Matcher keys = Pattern.compile("'(\\w+)' =>").matcher(shape);
    List<String> names = new ArrayList<>();
    while (keys.find()) {
      names.add(keys.group(1));
    }
    assertThat(names).containsExactly("id", "name", "error", "cardId");
    return ImportDatabase.query(
            "SELECT id, name, error, card_id AS cardId FROM taskora.trello_import_file WHERE"
                + " board_id = ? AND status = ? ORDER BY id LIMIT "
                + Integer.parseInt(limit),
            BOARD_ID,
            failed)
        .stream()
        .map(row -> {
          Map<String, Object> out = new LinkedHashMap<>();
          names.forEach(n -> out.put(n, row.get(n)));
          return out;
        })
        .toList();
  }

  private void queue(String kind) {
    switch (kind) {
      case "vide" -> {}
      case "en attente" -> files(1, 3, "pending", 1000);
      case "en échec" -> files(1, 3, "failed", 1000);
      case "mixte" -> {
        files(1, 3, "pending", 1000);
        files(10, 2, "done", 500);
        files(20, 2, "failed", 70);
        set(file(BOARD_ID, CARD_2, 30, "é \"n°1\" </a>.pdf"), "status = 'failed', error = NULL");
        set(file(31), "error = 'délai 2'");
      }
      case "101 échecs" -> {
        files(1, 101, "failed", 1);
        files(200, 1, "pending", 2_000_000_000);
        files(201, 1, "pending", 2_000_000_000);
      }
      default -> throw new IllegalArgumentException(kind);
    }
    // Un autre tableau ne compte jamais.
    file(OTHER_BOARD_ID, 70020, 900, "autre.bin");
  }

  @ParameterizedTest(name = "[{index}] file {0}")
  @ValueSource(strings = {"vide", "en attente", "en échec", "mixte", "101 échecs"})
  @DisplayName(
      "SC-IMPORT-066 l'état lu par la route est celui que Symfony calcule sur la même file")
  void sameStateAsSymfony(String kind) {
    queue(kind);
    Map<String, Object> expected = symfonyStats();
    expected.put("failures", symfonyFailures());

    JsonNode state = state();

    assertThat(state).isEqualTo(tree(JSON.writeValueAsString(expected)));
    assertThat(state.propertyNames()).containsExactlyElementsOf(expected.keySet());
    state
        .get("failures")
        .forEach(
            f -> assertThat(f.propertyNames()).containsExactly("id", "name", "error", "cardId"));
  }

  // ------------------------------------------------------------------ tranches

  private static Map<?, ?> contract() throws IOException {
    try (InputStream in = Files.newInputStream(CONTRACT)) {
      return new Yaml().load(in);
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-066 les 4 routes de T2 et les 2 de T1 tombent chacune dans le motif de leur seule"
          + " tranche et sont servies")
  void eachRouteInItsOwnTranche() throws IOException {
    Map<?, ?> root = contract();
    Map<String, Map<?, ?>> tranches = new LinkedHashMap<>();
    ((Map<?, ?>) root.get("x-tranches"))
        .forEach((name, tranche) -> {
          if (((Map<?, ?>) tranche).containsKey("nginx")) {
            tranches.put(name.toString(), (Map<?, ?>) tranche);
          }
        });
    assertThat(tranches).containsOnlyKeys("T1", "T2");
    assertThat(tranches.get("T1").get("upstream")).isEqualTo("IMPORT_T1_UPSTREAM");
    assertThat(tranches.get("T2").get("upstream")).isEqualTo("IMPORT_T2_UPSTREAM");
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me"))
            .willReturn(okJson("{\"fullName\":\"n\",\"username\":\"u\"}")));

    Map<String, String> served = new LinkedHashMap<>();
    for (Map.Entry<?, ?> path : ((Map<?, ?>) root.get("paths")).entrySet()) {
      String uri = path.getKey().toString().replace("{id}", String.valueOf(BOARD_ID));
      for (Map.Entry<?, ?> operation : ((Map<?, ?>) path.getValue()).entrySet()) {
        if (!(operation.getValue() instanceof Map<?, ?> map) || !map.containsKey("operationId")) {
          continue;
        }
        String id = map.get("operationId").toString();
        List<String> matching =
            tranches.entrySet().stream()
                .filter(
                    t -> Pattern.compile(t.getValue().get("nginx").toString()).matcher(uri).find())
                .map(Map.Entry::getKey)
                .toList();
        assertThat(matching).as("motifs qui prennent %s", uri).hasSize(1);
        assertThat((List<?>) tranches.get(matching.getFirst()).get("operations"))
            .as("tranche de %s", id)
            .map(Object::toString)
            .contains(id);
        String method = operation.getKey().toString().toUpperCase(Locale.ROOT);
        String body = "POST".equals(method) && !uri.endsWith("/retry") ? CREDENTIALS : null;
        HttpResponse<String> r = send(request(method, uri, ALICE, body));
        served.put(id, matching.getFirst() + " " + r.statusCode());
        if ("importTrello".equals(id)) {
          assertThat(r.body()).contains("Fichier manquant ou trop volumineux (20 Mo max).");
        }
      }
    }

    assertThat(served)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "checkTrello", "T1 200",
                "importTrello", "T1 400",
                "getTrelloFiles", "T2 200",
                "abandonTrelloFiles", "T2 200",
                "transferTrelloFiles", "T2 200",
                "retryTrelloFiles", "T2 200"));
  }
}

package com.taskora.gateway.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.compat.GatewayMirrorCompatTest.Seen;
import com.taskora.gateway.compat.MirrorCorpus.Case;
import com.taskora.gateway.compat.MirrorCorpus.Who;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.RouteTable;
import com.taskora.gateway.support.NginxRoutingOracle;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * SC-GW-029 — périmètre du miroir. Sans pile (verify ordinaire) : chaque opération des contrats
 * OpenAPI (hors internes) est comparée, les écarts du corpus sont dans la liste fermée, la
 * normalisation ne masque rien d'autre. La seule méthode {@code compat} contrôle les écarts
 * observés par la passe B.
 */
class GatewayMirrorScopeTest {
  private static final Set<String> NAMED_GAPS = Set.of("GD-1", "GD-2", "GD-3", "GD-4", "GD-5");
  private static final Set<String> METHODS =
      Set.of("get", "head", "post", "put", "patch", "delete");
  private static final List<Case> CORPUS = MirrorCorpus.cases();

  private static Path contracts() {
    Path dir = Path.of("").toAbsolutePath();
    while (dir != null) {
      Path candidate = dir.resolve("docs/contracts/openapi");
      if (Files.isDirectory(candidate)) {
        return candidate;
      }
      dir = dir.getParent();
    }
    throw new IllegalStateException("docs/contracts/openapi introuvable : monter tout le dépôt");
  }

  /** « MÉTHODE /chemin » de tous les contrats publics. */
  private static List<String> operations() throws IOException {
    List<String> operations = new ArrayList<>();
    List<Path> files;
    try (Stream<Path> found = Files.list(contracts())) {
      files =
          found.filter(p -> p.getFileName().toString().endsWith("-service.yaml")).sorted().toList();
    }
    assertThat(files).hasSizeGreaterThanOrEqualTo(5);
    for (Path file : files) {
      try (InputStream in = Files.newInputStream(file)) {
        Map<String, Object> doc = new Yaml().load(in);
        List<?> servers = (List<?>) doc.get("servers");
        String base = String.valueOf(((Map<?, ?>) servers.getFirst()).get("url"));
        String prefix = "/".equals(base) ? "" : base;
        ((Map<?, ?>) doc.get("paths"))
            .forEach((path, item) ->
                ((Map<?, ?>) item)
                    .keySet().stream()
                        .map(String::valueOf)
                        .filter(METHODS::contains)
                        .forEach(
                            m -> operations.add(m.toUpperCase(Locale.ROOT) + " " + prefix + path)));
      }
    }
    return operations;
  }

  private static boolean covers(Case c, String operation) {
    String[] parts = operation.split(" ", 2);
    if (c.gap() != null || !c.method().equals(parts[0])) {
      return false;
    }
    // Les fichiers servis par /uploads sont désignés par le repère {file}.
    if ("/uploads/{key}".equals(parts[1])) {
      return "{file}".equals(c.path());
    }
    String regex = parts[1].replaceAll("\\{[^}]+}", "[^/]+");
    return c.path().split("\\?")[0].matches(regex);
  }

  @Test
  @DisplayName("SC-GW-029 chaque route des contrats OpenAPI est comparée par le miroir")
  void everyContractRouteIsCompared() throws IOException {
    List<String> operations = operations();
    assertThat(operations).hasSizeGreaterThan(70);
    assertThat(operations.stream().filter(o -> CORPUS.stream().noneMatch(c -> covers(c, o))))
        .as("routes des contrats ni comparées ni rattachées à un écart nommé")
        .isEmpty();
  }

  @Test
  @DisplayName("SC-GW-029 les écarts du corpus sont GD-1 et GD-3 à GD-5 (GD-2 : test de routage)")
  void corpusGapsAreTheClosedList() {
    Set<String> used =
        CORPUS.stream().map(Case::gap).filter(Objects::nonNull).collect(Collectors.toSet());
    assertThat(used).containsExactlyInAnyOrder("GD-1", "GD-3", "GD-4", "GD-5");
    assertThat(NAMED_GAPS).containsAll(used);
    // GD-1 ne vaut que sans jeton valide ; GD-3 et GD-4 que sur les chemins visés.
    assertThat(CORPUS.stream().filter(c -> "GD-1".equals(c.gap())).map(Case::who))
        .containsOnly(Who.NONE, Who.INVALID);
    assertThat(CORPUS.stream().filter(c -> "GD-3".equals(c.gap())))
        .allMatch(c -> c.path().matches(".*[\\\\^\"<>`].*"));
    assertThat(CORPUS.stream().filter(c -> "GD-4".equals(c.gap())))
        .noneMatch(c -> c.path().startsWith("/api/"));
    // GD-5 : sans jeton valide, sur les seules routes d'attachment-service.
    assertThat(CORPUS.stream().filter(c -> "GD-5".equals(c.gap())))
        .allMatch(c -> c.who() == Who.NONE || c.who() == Who.INVALID)
        .allMatch(c -> "ATTACHMENT".equals(RouteTable.resolve(c.method(), c.path()).name()));
  }

  private static String sample(String path) {
    return FamilyRoutes.fill(path, 1, 1, 1, 1).replace("999999999", "1");
  }

  @Test
  @DisplayName(
      "SC-GW-001 chaque route jouée sur la pile est de sa famille, chaque voisine sans service, et"
          + " chaque emplacement de nginx.conf est joué")
  void routesAndNeighboursMatchTheRoutingTable() {
    assertThat(FamilyRoutes.GROUPS.stream().map(FamilyRoutes.Group::name).distinct()).hasSize(13);
    assertThat(FamilyRoutes.GROUPS.stream().map(FamilyRoutes.Group::service).distinct())
        .containsExactlyInAnyOrderElementsOf(
            EnumSet.complementOf(EnumSet.of(Family.DEFAULT)).stream().map(Family::name).toList());
    NginxRoutingOracle nginx = NginxRoutingOracle.load();
    for (FamilyRoutes.Group group : FamilyRoutes.GROUPS) {
      for (String path : group.paths()) {
        assertThat(RouteTable.resolve("GET", sample(path)).name())
            .as(path)
            .isEqualTo(group.service());
        assertThat(nginx.resolve("GET", sample(path))).as(path).isEqualTo(group.service());
      }
    }
    for (String path : FamilyRoutes.NEIGHBOURS) {
      assertThat(RouteTable.resolve("GET", sample(path))).as(path).isEqualTo(Family.DEFAULT);
      assertThat(nginx.resolve("GET", sample(path))).as(path).isEqualTo(NginxRoutingOracle.DEFAULT);
    }
    Set<String> played =
        FamilyRoutes.GROUPS.stream()
            .flatMap(g -> g.paths().stream())
            .map(GatewayMirrorScopeTest::sample)
            .collect(Collectors.toSet());
    // Chemins développés des expressions de nginx.conf, sans les variantes limites de l'oracle.
    assertThat(
            nginx.corpus().stream()
                .filter(p -> !p.matches(".*(X|/|/x|/x/y|zz|zz/1)$"))
                .filter(p -> !"/api/me".equals(p))
                .filter(p -> !NginxRoutingOracle.DEFAULT.equals(nginx.resolve("GET", p)))
                .map(p -> p.replace("/abc/", "/1/")))
        .as("routes de nginx.conf absentes de FamilyRoutes")
        .isSubsetOf(played);
  }

  private static Seen seen(int status, String body, String... headers) {
    Map<String, List<String>> all = new LinkedHashMap<>();
    for (int i = 0; i < headers.length; i += 2) {
      all.put(headers[i], List.of(headers[i + 1]));
    }
    return new Seen("cas", status, all, body);
  }

  @Test
  @DisplayName("SC-GW-029 GD-5 n'admet que nosniff en plus sur un même 401")
  void gd5AdmitsOnlyTheAddedNosniff() {
    // Corps en base64, comme dans les réponses enregistrées.
    String body = "YQ==";
    String other = "Yg==";
    String type = "Content-Type";
    String json = "application/json";
    String nosniff = "X-Content-Type-Options";
    String marker = "X-Taskora-Backend";
    Seen legacy = seen(401, body, type, json, marker, "attachment");
    Seen gateway = seen(401, body, type, json, nosniff, "nosniff");
    assertThat(GatewayMirrorCompatTest.matchesGap("GD-5", legacy, gateway)).isTrue();
    assertThat(
            GatewayMirrorCompatTest.matchesGap(
                "GD-5",
                seen(401, body, type, json),
                seen(401, body, type, json, nosniff, "nosniff")))
        .isTrue();
    for (Seen refused :
        List.of(
            seen(401, body, type, json),
            seen(403, body, type, json, nosniff, "nosniff"),
            seen(401, other, type, json, nosniff, "nosniff"),
            seen(401, body, nosniff, "nosniff"),
            seen(401, body, type, json, nosniff, "autre"),
            seen(401, body, type, json, nosniff, "nosniff", "Vary", "Origin"))) {
      assertThat(GatewayMirrorCompatTest.matchesGap("GD-5", legacy, refused)).isFalse();
    }
    // En-tête perdu (le cas inverse) et marqueur d'un autre service : jamais admis.
    assertThat(GatewayMirrorCompatTest.matchesGap("GD-5", gateway, legacy)).isFalse();
    assertThat(
            GatewayMirrorCompatTest.matchesGap(
                "GD-5", seen(401, body, type, json, marker, "board"), gateway))
        .isFalse();
  }

  @Test
  @DisplayName(
      "SC-GW-002 le corpus couvre chaque famille, les erreurs 400 à 413, les fichiers et les chemins encodés")
  void corpusCoversFamiliesErrorsAndFiles() {
    List<Case> compared =
        CORPUS.stream().filter(c -> c.gap() == null && c.path().startsWith("/api/")).toList();
    Set<Family> families =
        compared.stream()
            .map(c ->
                RouteTable.resolve(
                    c.method(), c.path().replaceAll("\\{[a-z]+}", "1").split("\\?")[0]))
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(Family.class)));
    assertThat(families).containsExactlyInAnyOrder(Family.values());
    assertThat(
            compared.stream()
                .map(c -> FamilyRoutes.groupOf(c.path()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()))
        .as("groupes de routes publiques couverts par le corpus")
        .containsExactlyInAnyOrderElementsOf(
            FamilyRoutes.GROUPS.stream().map(FamilyRoutes.Group::name).toList());
    assertThat(CORPUS.stream().flatMap(c -> c.expect().stream()))
        .contains(200, 201, 204, 400, 401, 403, 404, 405, 413);
    assertThat(CORPUS).anyMatch(c -> c.path().contains("%2F"));
    assertThat(CORPUS).anyMatch(c -> "{file}".equals(c.path()));
    assertThat(CORPUS.stream().map(Case::label).distinct().count()).isEqualTo(CORPUS.size());
  }

  @Test
  @DisplayName("SC-GW-029 la normalisation ne masque que la liste fermée")
  void normalisationIsClosed() {
    String body =
        "{\"id\":12,\"title\":\"12 2026-01-02T03:04:05+00:00\",\"position\":3,"
            + "\"dueDate\":\"2031-05-06T10:00:00+00:00\",\"createdAt\":\"2026-12-24T08:09:10+01:00\","
            + "\"url\":\"\\/uploads\\/2026\\/12\\/0123456789abcdef0123456789abcdef\\/a.png\"}";
    assertThat(MirrorNormalizer.normalize(body, "abcd1234"))
        .isEqualTo(
            "{\"id\":<id>,\"title\":\"12 2026-01-02T03:04:05+00:00\",\"position\":3,"
                + "\"dueDate\":\"2031-05-06T10:00:00+00:00\",\"createdAt\":\"0000-00-00T00:00:00+00:00\","
                + "\"url\":\"\\/uploads\\/<date>\\/<hex>\\/a.png\"}");
    assertThat(MirrorNormalizer.ID_FIELDS).hasSize(9);
    assertThat(MirrorNormalizer.DATE_FIELDS).hasSize(7);
  }

  @Test
  @Tag("compat")
  @DisplayName("SC-GW-029 tout écart observé par la passe B est GD-1 à GD-5")
  void observedGapsAreNamed() throws IOException {
    Path dir = Path.of(CompatTarget.require("compat.mirror.dir"));
    assertThat(Files.readAllLines(dir.resolve("unnamed-gaps.txt"))).isEmpty();
    List<String> observed = Files.readAllLines(dir.resolve("observed-gaps.txt"));
    assertThat(observed)
        .as("écarts attendus à travers la gateway : une liste vide signale une passe sans elle")
        .isNotEmpty()
        .allMatch(line -> NAMED_GAPS.contains(line.split(" ")[0]));
  }
}

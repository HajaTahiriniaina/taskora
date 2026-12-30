package com.taskora.gateway.compat;

import static com.taskora.gateway.compat.GatewayCompatStack.WEB;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.compat.MirrorCorpus.Capture;
import com.taskora.gateway.compat.MirrorCorpus.Case;
import com.taskora.gateway.compat.MirrorCorpus.Who;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.RouteTable;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-GW-002 et SC-GW-029 — miroir à travers {@code web}. {@code -Dcompat.mirror.phase=record}
 * (passe A, {@code legacy}) enregistre les réponses normalisées ; {@code compare} (passe B, {@code
 * gateway:8080}) rejoue le même corpus sur un jeu neuf et compare statut, corps et en-têtes. L'état
 * effectif du fichier d'amonts est contrôlé : une passe jouée dans le mauvais état échoue. Tout le
 * corpus est joué et comparé avant l'échec, qui liste tous les écarts.
 */
@Tag("compat")
class GatewayMirrorCompatTest {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)}");

  /** En-têtes comparés (liste fermée). Content-Length : seulement pour un corps non JSON. */
  private static final List<String> HEADERS =
      List.of(
          "Content-Type",
          "Cache-Control",
          "Location",
          "Content-Disposition",
          "Allow",
          "WWW-Authenticate",
          "Retry-After",
          "Vary",
          "X-Content-Type-Options",
          "Content-Security-Policy",
          "X-Taskora-Backend");

  /** Réponse enregistrée d'un cas. */
  record Seen(String label, int status, Map<String, List<String>> headers, String body) {}

  @Test
  @DisplayName(
      "SC-GW-002 SC-GW-029 mêmes statuts, corps et en-têtes avec et sans gateway, hors GD-1 et GD-3 à GD-5")
  void sameResponsesWithAndWithoutGateway() throws IOException {
    String phase = CompatTarget.require("compat.mirror.phase");
    assertThat(phase).isIn("record", "compare");
    Path dir = Path.of(CompatTarget.require("compat.mirror.dir"));
    boolean compare = "compare".equals(phase);
    assertThat(GatewayCompatStack.gatewayEffective())
        .as("état effectif du fichier d'amonts pour la phase %s", phase)
        .isEqualTo(compare);

    Instant start = Instant.now().minusSeconds(1);
    List<String> failures = new ArrayList<>();
    List<Seen> seen = play(failures);
    Path reference = dir.resolve("reference.json");
    String logs = GatewayCompatStack.logsSince("gateway", start);
    if (!compare) {
      collect(
          failures,
          () ->
              assertThat(logs)
                  .as("passe de référence : aucune requête par la gateway")
                  .doesNotContainPattern("(GET|POST) /api/\\S* [0-9]{3} [A-Z0-9_]+ [0-9]+ms"));
      // Écrite même avec des écarts (la passe échoue) : la comparaison les rapporte aussi.
      Files.createDirectories(dir);
      Files.write(reference, JSON.writeValueAsBytes(seen));
    } else {
      collect(failures, () -> assertPassedThroughTheGateway(logs));
      if (Files.exists(reference)) {
        compare(
            Arrays.asList(JSON.readValue(Files.readAllBytes(reference), Seen[].class)),
            seen,
            dir,
            failures);
      } else {
        failures.add("référence de la passe legacy absente : " + reference);
      }
    }
    assertThat(failures).as("tous les écarts de la phase %s", phase).isEmpty();
  }

  private static void collect(List<String> failures, Runnable check) {
    try {
      check.run();
    } catch (AssertionError e) {
      failures.add(e.getMessage());
    }
  }

  private static void compare(List<Seen> before, List<Seen> after, Path dir, List<String> failures)
      throws IOException {
    List<Case> corpus = MirrorCorpus.cases();
    assertThat(before).hasSize(corpus.size());
    assertThat(after).hasSize(corpus.size());
    List<String> unnamed = new ArrayList<>();
    List<String> observed = new ArrayList<>();
    for (int i = 0; i < corpus.size(); i++) {
      Case c = corpus.get(i);
      Seen legacy = before.get(i);
      Seen gateway = after.get(i);
      assertThat(gateway.label()).isEqualTo(legacy.label());
      if (legacy.equals(gateway)) {
        continue;
      }
      if (c.gap() != null && matchesGap(c.gap(), legacy, gateway)) {
        observed.add(c.gap() + " " + c.label());
      } else {
        unnamed.add(
            c.label() + "\n  sans : " + describe(legacy) + "\n  avec : " + describe(gateway));
      }
    }
    Files.write(dir.resolve("observed-gaps.txt"), observed);
    Files.write(dir.resolve("unnamed-gaps.txt"), unnamed);
    unnamed.forEach(gap -> failures.add("écart non nommé entre les deux passes : " + gap));
  }

  static boolean matchesGap(String gap, Seen legacy, Seen gateway) {
    String body = new String(Base64.getDecoder().decode(gateway.body()), StandardCharsets.UTF_8);
    return switch (gap) {
      case MirrorCorpus.GD1 ->
          List.of(400, 404, 405, 413).contains(legacy.status())
              && gateway.status() == 401
              && body.matches(
                  "\\{\"code\":401,\"message\":\"(JWT Token not found|Invalid JWT Token)\"}");
      case MirrorCorpus.GD3 -> gateway.status() == 400;
      case MirrorCorpus.GD4 -> gateway.status() == 404;
      case MirrorCorpus.GD5 -> addsOnlyNosniff(legacy, gateway);
      default -> false;
    };
  }

  /**
   * GD-5 : même 401, avec {@code nosniff} en plus. Seule autre différence admise : le marqueur de
   * test {@code X-Taskora-Backend: attachment}, que la gateway ne pose pas sur ses propres refus
   * (éteint en exploitation).
   */
  private static boolean addsOnlyNosniff(Seen legacy, Seen gateway) {
    Map<String, List<String>> expected = new HashMap<>(legacy.headers());
    if (expected.containsKey("X-Content-Type-Options")) {
      return false;
    }
    expected.put("X-Content-Type-Options", List.of("nosniff"));
    expected.remove("X-Taskora-Backend", List.of("attachment"));
    return legacy.status() == 401
        && gateway.status() == 401
        && legacy.body().equals(gateway.body())
        && expected.equals(gateway.headers());
  }

  private static String describe(Seen s) {
    String body = new String(Base64.getDecoder().decode(s.body()), StandardCharsets.UTF_8);
    return s.status() + " " + s.headers() + " " + body.substring(0, Math.min(400, body.length()));
  }

  private static List<Seen> play(List<String> failures) {
    String run = UUID.randomUUID().toString().substring(0, 8);
    Map<String, String> values = new HashMap<>(Map.of("run", run));
    List<Seen> seen = new ArrayList<>();
    for (Case c : MirrorCorpus.cases()) {
      try {
        seen.add(playOne(c, values, run, failures));
      } catch (AssertionError | RuntimeException e) {
        failures.add(c.label() + " : " + e);
        seen.add(new Seen(c.label(), 0, Map.of(), ""));
      }
    }
    return seen;
  }

  private static Seen playOne(
      Case c, Map<String, String> values, String run, List<String> failures) {
    if (c.settle()) {
      settle(c, values);
    }
    RawHttp.Response r = send(c, values);
    boolean expected = c.expect().isEmpty() ? r.status() < 500 : c.expect().contains(r.status());
    if (!expected) {
      String body = MirrorNormalizer.normalize(r.bodyText(), run);
      failures.add(
          c.label()
              + " → "
              + r.status()
              + ", attendu "
              + (c.expect().isEmpty() ? "< 500" : c.expect())
              + " "
              + body.substring(0, Math.min(400, body.length())));
    }
    for (Capture capture : c.captures()) {
      JsonNode picked = capture.pick().apply(JSON.readTree(r.bodyText()));
      if (picked.isMissingNode()) {
        failures.add(c.label() + " : valeur « " + capture.name() + " » absente");
      } else {
        values.put(capture.name(), picked.asString());
      }
    }
    return record(c, r, run);
  }

  private static Seen record(Case c, RawHttp.Response r, String run) {
    String type = r.header("Content-Type");
    boolean json = type != null && type.contains("json");
    Map<String, List<String>> headers = new LinkedHashMap<>();
    for (String name : HEADERS) {
      List<String> found =
          r.headers(name).stream().map(v -> MirrorNormalizer.normalize(v, run)).toList();
      if (!found.isEmpty()) {
        headers.put(name, found);
      }
    }
    if (!json && type != null && !type.contains("html") && r.header("Content-Length") != null) {
      headers.put("Content-Length", r.headers("Content-Length"));
    }
    byte[] body =
        json || (type != null && type.contains("html"))
            ? MirrorNormalizer.normalize(r.body(), run)
            : r.body();
    return new Seen(c.label(), r.status(), headers, Base64.getEncoder().encodeToString(body));
  }

  private static RawHttp.Response send(Case c, Map<String, String> values) {
    List<String> headers = new ArrayList<>();
    if (c.who() == Who.INVALID) {
      headers.add("Authorization: Bearer abc.def.ghi");
    } else if (c.who() != Who.NONE) {
      String token = values.get(c.who().name().toLowerCase(java.util.Locale.ROOT) + "Token");
      headers.add("Authorization: Bearer " + token);
    }
    byte[] body = null;
    long declared = -1;
    if (c.body() != null) {
      headers.add("Content-Type: " + c.body().contentType());
      declared = c.body().declared();
      if (c.body().bytes() != null) {
        body =
            c.body().contentType().startsWith("application/json")
                ? fill(new String(c.body().bytes(), StandardCharsets.UTF_8), values)
                    .getBytes(StandardCharsets.UTF_8)
                : c.body().bytes();
      }
    } else if (!List.of("GET", "HEAD", "OPTIONS").contains(c.method())) {
      declared = 0;
    }
    return GatewayWire.send(WEB, c.method(), fill(c.path(), values), headers, body, declared);
  }

  private static String fill(String text, Map<String, String> values) {
    Matcher m = PLACEHOLDER.matcher(text);
    return m.replaceAll(r -> {
      String value = values.get(r.group(1));
      assertThat(value).as("repère {%s} sans valeur", r.group(1)).isNotNull();
      return Matcher.quoteReplacement(value);
    });
  }

  /** Les notifications arrivent par l'outbox : attendre qu'au moins deux soient là et stables. */
  private static void settle(Case c, Map<String, String> values) {
    String[] previous = {""};
    GatewayCompatStack.await(
        "notifications stables",
        java.time.Duration.ofSeconds(90),
        () -> {
          String now = send(c, values).bodyText();
          boolean stable = now.equals(previous[0]) && JSON.readTree(now).at("/unread").asInt() >= 2;
          previous[0] = now;
          if (!stable) {
            GatewayCompatStack.pause(3_000);
          }
          return stable;
        });
  }

  /** Chaque famille du corpus a au moins une ligne au journal d'accès de la gateway. */
  private static void assertPassedThroughTheGateway(String logs) {
    List<String> missing =
        MirrorCorpus.cases().stream()
            .filter(c -> c.path().startsWith("/api/") && c.gap() == null)
            .filter(c -> c.body() == null || c.body().declared() < 0)
            .map(c ->
                RouteTable.resolve(
                    c.method(), c.path().replaceAll("\\{[a-z]+}", "1").split("\\?")[0]))
            .distinct()
            .map(Family::name)
            .filter(f ->
                !Pattern.compile(" /api/\\S* [0-9]{3} " + f + " [0-9]+ms").matcher(logs).find())
            .toList();
    assertThat(missing).as("familles absentes du journal de la gateway").isEmpty();
    // Le journal n'écrit que le service : chaque groupe de routes se reconnaît à son chemin.
    List<String> groups =
        MirrorCorpus.cases().stream()
            .filter(c -> c.path().startsWith("/api/") && c.gap() == null)
            .filter(c -> c.body() == null || c.body().declared() < 0)
            .map(c -> FamilyRoutes.groupOf(c.path()))
            .filter(java.util.Objects::nonNull)
            .distinct()
            .toList();
    assertThat(
            FamilyRoutes.GROUPS.stream()
                .filter(g -> groups.contains(g.name()))
                .filter(g ->
                    g.paths().stream()
                        .noneMatch(path ->
                            Pattern.compile(
                                    " "
                                        + FamilyRoutes.regex(path)
                                        + " [0-9]{3} "
                                        + g.service()
                                        + " [0-9]+ms")
                                .matcher(logs)
                                .find()))
                .map(FamilyRoutes.Group::name))
        .as("groupes de routes absents du journal de la gateway")
        .isEmpty();
  }
}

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
 * effectif du fichier d'amonts est contrôlé : une passe jouée dans le mauvais état échoue.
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
      "SC-GW-002 SC-GW-029 mêmes statuts, corps et en-têtes avec et sans gateway, hors GD-1, GD-3 et GD-4")
  void sameResponsesWithAndWithoutGateway() throws IOException {
    String phase = CompatTarget.require("compat.mirror.phase");
    assertThat(phase).isIn("record", "compare");
    Path dir = Path.of(CompatTarget.require("compat.mirror.dir"));
    boolean compare = "compare".equals(phase);
    assertThat(GatewayCompatStack.gatewayEffective())
        .as("état effectif du fichier d'amonts pour la phase %s", phase)
        .isEqualTo(compare);

    Instant start = Instant.now().minusSeconds(1);
    List<Seen> seen = play();
    Path reference = dir.resolve("reference.json");
    if (!compare) {
      assertThat(GatewayCompatStack.logsSince("gateway", start))
          .as("passe de référence : aucune requête par la gateway")
          .doesNotContainPattern("(GET|POST) /api/\\S* [0-9]{3} [A-Z0-9_]+ [0-9]+ms");
      Files.createDirectories(dir);
      Files.write(reference, JSON.writeValueAsBytes(seen));
      return;
    }
    assertPassedThroughTheGateway(GatewayCompatStack.logsSince("gateway", start));
    compare(Arrays.asList(JSON.readValue(Files.readAllBytes(reference), Seen[].class)), seen, dir);
  }

  private static void compare(List<Seen> before, List<Seen> after, Path dir) throws IOException {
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
    Files.write(dir.resolve("observed-gaps.txt"), observed, StandardCharsets.UTF_8);
    Files.write(dir.resolve("unnamed-gaps.txt"), unnamed, StandardCharsets.UTF_8);
    assertThat(unnamed).as("écarts non nommés entre les deux passes").isEmpty();
  }

  private static boolean matchesGap(String gap, Seen legacy, Seen gateway) {
    String body = new String(Base64.getDecoder().decode(gateway.body()), StandardCharsets.UTF_8);
    return switch (gap) {
      case MirrorCorpus.GD1 ->
          List.of(400, 404, 405, 413).contains(legacy.status())
              && gateway.status() == 401
              && body.matches(
                  "\\{\"code\":401,\"message\":\"(JWT Token not found|Invalid JWT Token)\"}");
      case MirrorCorpus.GD3 -> gateway.status() == 400;
      case MirrorCorpus.GD4 -> gateway.status() == 404;
      default -> false;
    };
  }

  private static String describe(Seen s) {
    String body = new String(Base64.getDecoder().decode(s.body()), StandardCharsets.UTF_8);
    return s.status() + " " + s.headers() + " " + body.substring(0, Math.min(400, body.length()));
  }

  private static List<Seen> play() {
    String run = UUID.randomUUID().toString().substring(0, 8);
    Map<String, String> values = new HashMap<>(Map.of("run", run));
    List<Seen> seen = new ArrayList<>();
    for (Case c : MirrorCorpus.cases()) {
      if (c.settle()) {
        settle(c, values);
      }
      RawHttp.Response r = send(c, values);
      String status = c.label() + " → " + r.status();
      if (c.expect().isEmpty()) {
        assertThat(r.status()).as(status).isLessThan(500);
      } else {
        assertThat(r.status()).as("%s %s", status, r.bodyText()).isIn(c.expect());
      }
      for (Capture capture : c.captures()) {
        JsonNode picked = capture.pick().apply(JSON.readTree(r.bodyText()));
        assertThat(picked.isMissingNode())
            .as("%s : valeur « %s » absente", c.label(), capture.name())
            .isFalse();
        values.put(capture.name(), picked.asString());
      }
      seen.add(record(c, r, run));
    }
    return seen;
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
  }
}

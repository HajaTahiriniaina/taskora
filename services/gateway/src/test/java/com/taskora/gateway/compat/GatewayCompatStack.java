package com.taskora.gateway.compat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Pile jetable de la gateway : adresses vues du réseau « backend », et pilotage des conteneurs par
 * le client Docker du conteneur de test (socket monté par {@code gateway-run.sh}). Toutes les
 * commandes visent les seuls conteneurs étiquetés du projet jetable.
 */
final class GatewayCompatStack {
  static final String PROJECT = CompatTarget.composeProject("compat.project");
  static final String WEB = CompatTarget.require("compat.web.url");
  static final String CLAIM = CompatTarget.require("compat.claim.url");
  static final String GATEWAY = CompatTarget.require("compat.gateway.url");

  static final String GATEWAY_KEY = "API_GATEWAY_UPSTREAM";
  static final String LEGACY = "legacy";
  static final String COUPURE = "gateway:8080";

  private GatewayCompatStack() {}

  /** Sortie d'une commande {@code docker …} ; échoue si le code de sortie n'est pas 0. */
  static String docker(String... args) {
    Result r = run(args);
    assertThat(r.exit()).as("docker %s : %s", String.join(" ", args), r.output()).isZero();
    return r.output();
  }

  /** Résultat d'une commande {@code docker …}. */
  record Result(int exit, String output) {}

  static Result run(String... args) {
    List<String> command = new ArrayList<>();
    command.add("docker");
    command.addAll(List.of(args));
    Path out = null;
    try {
      out = Files.createTempFile("gateway-compat", ".log");
      Process p =
          new ProcessBuilder(command)
              .redirectErrorStream(true)
              .redirectOutput(out.toFile())
              .start();
      if (!p.waitFor(120, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IllegalStateException("commande docker sans fin : " + args[0]);
      }
      return new Result(p.exitValue(), Files.readString(out, StandardCharsets.UTF_8).strip());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrompu", e);
    } finally {
      if (out != null) {
        out.toFile().delete();
      }
    }
  }

  /** Identifiant du conteneur (même arrêté) d'un service du projet jetable. */
  static String container(String service) {
    String id =
        docker(
            "ps",
            "-aq",
            "--filter",
            "label=com.docker.compose.project=" + PROJECT,
            "--filter",
            "label=com.docker.compose.service=" + service);
    assertThat(id.lines().count()).as("conteneur unique du service %s", service).isEqualTo(1);
    return id;
  }

  /** Valeurs effectives du fichier d'amonts ({@code taskora-upstream show}). */
  static Map<String, String> upstreams() {
    String out = docker("exec", container("web"), "taskora-upstream", "show");
    Map<String, String> values = new LinkedHashMap<>();
    out.lines()
        .filter(l -> l.matches("[A-Z0-9_]+=.*"))
        .forEach(l -> values.put(l.substring(0, l.indexOf('=')), l.substring(l.indexOf('=') + 1)));
    assertThat(values).containsKeys(GATEWAY_KEY);
    return values;
  }

  /** Commute une ou plusieurs clés ({@code CLE=valeur}) dans la même commande. */
  static void set(String... assignments) {
    List<String> args =
        new ArrayList<>(List.of("exec", container("web"), "taskora-upstream", "set"));
    args.addAll(List.of(assignments));
    docker(args.toArray(String[]::new));
  }

  static boolean gatewayEffective() {
    return COUPURE.equals(upstreams().get(GATEWAY_KEY));
  }

  /** Attend qu'un service soit sain (sonde de compose). */
  static void awaitHealthy(String service) {
    String id = container(service);
    await(
        service + " sain",
        Duration.ofSeconds(180),
        () -> "healthy".equals(run("inspect", "-f", "{{.State.Health.Status}}", id).output()));
  }

  /** Journaux d'un service depuis un instant (stdout et stderr). */
  static String logsSince(String service, Instant since) {
    return docker("logs", "--since", since.toString(), container(service));
  }

  /** Condition à réessayer. */
  interface Condition {
    boolean met();
  }

  /** Réessaie toutes les 200 ms jusqu'à l'échéance ; rend la durée écoulée. */
  static Duration await(String what, Duration limit, Condition condition) {
    long start = System.nanoTime();
    while (true) {
      if (condition.met()) {
        return Duration.ofNanos(System.nanoTime() - start);
      }
      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .as("délai dépassé : %s", what)
          .isLessThan(limit);
      pause(200);
    }
  }

  static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrompu", e);
    }
  }
}

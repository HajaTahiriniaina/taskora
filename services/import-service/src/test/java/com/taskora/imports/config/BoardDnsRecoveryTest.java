package com.taskora.imports.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.taskora.imports.adapter.out.internal.HttpBoardImportClient;
import com.taskora.imports.application.port.out.BoardImportException;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * D-DNS : board-service est rejoint dès que son nom se résout à nouveau, et en moins de 10 s quand
 * le nom change d'adresse (conteneur recréé).
 *
 * <p>La JVM garde en cache les échecs de résolution (10 s par défaut) comme les réussites (30 s).
 * Ces caches sont globaux : chaque cas s'exécute dans une JVM neuve, démarrée avec les options de
 * l'image (Dockerfile) puis par {@code main}, qui refuse ici la configuration vide avant toute
 * connexion. La résolution est simulée par {@code jdk.net.hosts.file}, relu à chaque recherche : ni
 * Docker, ni réseau extérieur. L'ancienne adresse est {@code ::1}, où le serveur de la sonde
 * n'écoute pas.
 */
class BoardDnsRecoveryTest {
  private static final String HOST = "board";

  @TempDir Path dir;

  @Test
  @DisplayName(
      "D-DNS board-service de nouveau résolu après un arrêt : l'appel suivant aboutit aussitôt")
  void reachesAsSoonAsTheNameResolvesAgain() throws Exception {
    assertThat(probe("retour")).contains("arrêté: injoignable").contains("relancé: joint");
  }

  @Test
  @DisplayName("D-DNS board-service changé d'adresse : de nouveau joint en moins de 10 s")
  void reachesTheNewAddressWithinTenSeconds() throws Exception {
    assertThat(probe("adresse"))
        .contains("ancienne adresse: injoignable")
        .contains("nouvelle adresse: joint");
  }

  /** Sortie de la sonde, lancée dans une JVM neuve. */
  private String probe(String scenario) throws Exception {
    Path hosts = Files.writeString(dir.resolve("hosts"), "");
    Path output = dir.resolve("probe.log");

    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.addAll(imageSystemProperties());
    command.add("-Djdk.net.hosts.file=" + hosts);
    // Environnement vide : sous Linux la sonde écrirait en ASCII et perdrait les accents.
    command.add("-Dstdout.encoding=UTF-8");
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add(Probe.class.getName());
    command.add(scenario);
    command.add(hosts.toString());
    ProcessBuilder builder =
        new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
    builder.environment().clear();
    Process process = builder.start();
    try {
      assertThat(process.waitFor(Duration.ofMinutes(1))).as("sonde terminée").isTrue();
    } finally {
      process.destroyForcibly();
    }
    return Files.readString(output);
  }

  /** Propriétés {@code -D} de {@code JAVA_TOOL_OPTIONS} de l'image livrée. */
  private static List<String> imageSystemProperties() throws IOException {
    Matcher options =
        Pattern.compile("JAVA_TOOL_OPTIONS=\"([^\"]*)\"")
            .matcher(Files.readString(Path.of("Dockerfile")));
    assertThat(options.find()).as("JAVA_TOOL_OPTIONS dans le Dockerfile").isTrue();
    return Pattern.compile("\\s+")
        .splitAsStream(options.group(1))
        .filter(option -> option.startsWith("-D"))
        .toList();
  }

  /**
   * Programme de la JVM neuve. La sonde tourne à l'arrêt, donc après tout réglage de {@code main}.
   */
  public static final class Probe {
    private Probe() {}

    public static void main(String[] args) {
      String scenario = args[0];
      Path hosts = Path.of(args[1]);
      Runtime.getRuntime().addShutdownHook(new Thread(() -> run(scenario, hosts)));
      ImportServiceApplication.main(new String[0]);
    }

    private static void run(String scenario, Path hosts) {
      HttpServer server = null;
      try {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
            "/",
            exchange -> {
              try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] result =
                    "{\"boardId\":1,\"cardLinks\":0}".getBytes(StandardCharsets.US_ASCII);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(201, result.length);
                exchange.getResponseBody().write(result);
              }
            });
        server.start();
        BoardImportPort client =
            new HttpBoardImportClient(
                "http://" + HOST + ":" + server.getAddress().getPort(), "secret-de-test");

        if ("retour".equals(scenario)) {
          IO.println("arrêté: " + outcome(client));
          Files.writeString(hosts, "127.0.0.1 " + HOST + "\n");
          IO.println("relancé: " + outcome(client));
        } else {
          Files.writeString(hosts, "::1 " + HOST + "\n");
          IO.println("ancienne adresse: " + outcome(client));
          Files.writeString(hosts, "127.0.0.1 " + HOST + "\n");
          IO.println("nouvelle adresse: " + outcomeWithinTenSeconds(client));
        }
      } catch (IOException | InterruptedException e) {
        IO.println("sonde: " + e);
      } finally {
        if (server != null) {
          server.stop(0);
        }
        System.out.flush();
      }
    }

    /** Réessaie jusqu'à la réussite, 10 s au plus. */
    private static String outcomeWithinTenSeconds(BoardImportPort client)
        throws InterruptedException {
      long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
      String outcome = "injoignable";
      while (!"joint".equals(outcome) && System.nanoTime() < deadline) {
        Thread.sleep(Duration.ofMillis(250));
        outcome = outcome(client);
      }
      return System.nanoTime() < deadline ? outcome : "injoignable";
    }

    private static String outcome(BoardImportPort client) {
      TrelloImportCommand command =
          new TrelloImportCommand(
              1,
              1,
              new TrelloImportCommand.Board("Sonde", null, "ocean"),
              List.of(),
              List.of(),
              List.of(),
              List.of(),
              List.of(),
              List.of(),
              List.of(),
              0);
      try {
        client.apply(command);
        return "joint";
      } catch (BoardImportException e) {
        return "injoignable";
      }
    }
  }
}

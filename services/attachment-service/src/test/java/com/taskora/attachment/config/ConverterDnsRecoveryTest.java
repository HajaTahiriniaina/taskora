package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.taskora.attachment.adapter.out.gotenberg.GotenbergDocumentConverter;
import com.taskora.attachment.application.port.out.ConversionFailedException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-ATTACH-055 et SC-ATTACH-058 : après un arrêt du convertisseur, la conversion reprend dès que
 * son nom se résout à nouveau, comme côté Symfony.
 *
 * <p>Un conteneur arrêté n'a plus de nom dans le DNS de Docker ; la JVM garde cet échec en cache
 * ({@code networkaddress.cache.negative.ttl}, 10 s par défaut). Le cache est global à la JVM : le
 * cas s'exécute dans une JVM neuve, démarrée avec les options de l'image (Dockerfile) puis par
 * {@code main}, qui refuse ici la configuration vide avant toute connexion. La résolution est
 * simulée par {@code jdk.net.hosts.file}, relu à chaque recherche : ni Docker, ni réseau, ni
 * attente.
 */
class ConverterDnsRecoveryTest {
  private static final String HOST = "converter";

  @TempDir Path dir;

  @Test
  @DisplayName(
      "SC-ATTACH-055 convertisseur de nouveau résolu après un arrêt : la conversion suivante réussit aussitôt")
  void convertsAsSoonAsTheConverterNameResolvesAgain() throws Exception {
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
    command.add(hosts.toString());
    command.add(dir.toString());
    ProcessBuilder builder =
        new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
    builder.environment().clear();
    Process process = builder.start();
    try {
      assertThat(process.waitFor(Duration.ofMinutes(1))).as("sonde terminée").isTrue();
    } finally {
      process.destroyForcibly();
    }

    assertThat(Files.readString(output))
        .contains("arrêté: ConnectException")
        .contains("relancé: converti");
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
      Path hosts = Path.of(args[0]);
      Path dir = Path.of(args[1]);
      Runtime.getRuntime().addShutdownHook(new Thread(() -> run(hosts, dir)));
      AttachmentServiceApplication.main(new String[0]);
    }

    private static void run(Path hosts, Path dir) {
      HttpServer server = null;
      try {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
            "/",
            exchange -> {
              try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] pdf = "%PDF-1.7\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
                exchange.sendResponseHeaders(200, pdf.length);
                exchange.getResponseBody().write(pdf);
              }
            });
        server.start();
        GotenbergDocumentConverter converter =
            new GotenbergDocumentConverter(
                URI.create("http://" + HOST + ":" + server.getAddress().getPort()),
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                1024);
        Path source = Files.writeString(dir.resolve("source"), "document");

        report("arrêté", converter, source, dir.resolve("first.pdf"));
        Files.writeString(hosts, "127.0.0.1 " + HOST + "\n", StandardOpenOption.APPEND);
        report("relancé", converter, source, dir.resolve("second.pdf"));
      } catch (IOException e) {
        IO.println("sonde: " + e);
      } finally {
        if (server != null) {
          server.stop(0);
        }
        System.out.flush();
      }
    }

    private static void report(
        String step, GotenbergDocumentConverter converter, Path source, Path target) {
      try {
        converter.convert(source, "docx", target);
        IO.println(step + ": converti");
      } catch (ConversionFailedException e) {
        IO.println(step + ": " + e.getMessage());
      }
    }
  }
}

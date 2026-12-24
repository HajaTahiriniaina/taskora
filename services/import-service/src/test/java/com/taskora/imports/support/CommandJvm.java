package com.taskora.imports.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Comme {@link ChildJvm}, avec des arguments de ligne de commande. Le processus est arrêté dès
 * qu'un serveur HTTP s'annonce : une commande n'en ouvre aucun (I-ADR-13).
 */
public final class CommandJvm {
  private static final String SERVER_STARTED = "Tomcat started on port";

  private CommandJvm() {}

  /** {@code exitCode} vaut -1 si le processus a dû être arrêté. */
  public record Result(int exitCode, String output, boolean servedHttp) {}

  public static Result run(Map<String, String> env, String... args) {
    try {
      Path tmp = Files.createTempDirectory("import-cli-");
      Path log = tmp.resolve("sortie.txt");
      List<String> command = new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      command.add("-Xmx512m");
      command.add("-Djava.io.tmpdir=" + tmp);
      command.add("-Dfile.encoding=UTF-8");
      command.add("-Dstdout.encoding=UTF-8");
      command.add("-Dstderr.encoding=UTF-8");
      command.add("-Dsun.jnu.encoding=UTF-8");
      command.addAll(ChildJvm.coverageAgent());
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(ChildJvm.MAIN);
      command.add("--server.port=0");
      command.add("--management.server.port=0");
      command.addAll(List.of(args));
      ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
      pb.redirectOutput(log.toFile());
      pb.environment().clear();
      pb.environment().putAll(env);
      Process p = pb.start();
      long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
      boolean served = false;
      while (!p.waitFor(Duration.ofMillis(200))) {
        served = read(log).contains(SERVER_STARTED);
        if (served || System.nanoTime() > deadline) {
          p.destroyForcibly().waitFor(Duration.ofSeconds(10));
          return new Result(-1, read(log), served);
        }
      }
      String out = read(log);
      return new Result(p.exitValue(), out, out.contains(SERVER_STARTED));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static String read(Path log) throws IOException {
    return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
  }
}

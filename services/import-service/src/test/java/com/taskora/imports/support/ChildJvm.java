package com.taskora.imports.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Lance {@code com.taskora.imports.config.ImportServiceApplication} dans un processus Java séparé,
 * avec le classpath des tests et un environnement <b>vide</b> complété par les seules variables
 * données (jamais celles de la machine ni de la CI).
 */
public final class ChildJvm {
  public static final String MAIN = "com.taskora.imports.config.ImportServiceApplication";

  private ChildJvm() {}

  public record Result(int exitCode, String output, boolean timedOut) {}

  /**
   * L'agent JaCoCo de la JVM de test, tel quel : la JVM fille ajoute ses mesures au même fichier
   * ({@code jacoco.exec} ou {@code jacoco-it.exec}, verrouillé par l'agent), que le build fusionne.
   * Liste vide sans JaCoCo.
   */
  static List<String> coverageAgent() {
    return ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
        .filter(a -> a.startsWith("-javaagent:") && a.contains("org.jacoco.agent"))
        .toList();
  }

  public static Result run(Map<String, String> env, long timeoutSeconds) {
    try {
      Path tmp = Files.createTempDirectory("import-child-");
      Path log = tmp.resolve("sortie.txt");
      List<String> command = new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      command.add("-Xmx256m");
      command.add("-Djava.io.tmpdir=" + tmp);
      command.add("-Dfile.encoding=UTF-8");
      command.add("-Dstdout.encoding=UTF-8");
      command.addAll(coverageAgent());
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(MAIN);
      command.add("--server.port=0");
      command.add("--management.server.port=0");
      ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
      pb.redirectOutput(log.toFile());
      pb.environment().clear();
      pb.environment().putAll(env);
      Process p = pb.start();
      boolean done = p.waitFor(Duration.ofSeconds(timeoutSeconds));
      if (!done) {
        p.destroyForcibly().waitFor(Duration.ofSeconds(10));
      }
      String out = Files.readString(log);
      return new Result(done ? p.exitValue() : -1, out, !done);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

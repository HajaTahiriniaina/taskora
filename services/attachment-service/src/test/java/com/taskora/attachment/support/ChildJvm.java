package com.taskora.attachment.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Lance {@code com.taskora.attachment.config.AttachmentServiceApplication} dans un processus Java
 * séparé, avec le classpath des tests et un environnement <b>vide</b> complété par les seules
 * variables données (jamais celles de la machine ni de la CI). Équivalent de {@code java -jar
 * attachment-service.jar …} pour SC-ATTACH-026, 027 et 028.
 */
public final class ChildJvm {
  public static final String MAIN = "com.taskora.attachment.config.AttachmentServiceApplication";

  private ChildJvm() {}

  /**
   * Résultat d'une exécution.
   *
   * @param exitCode code de sortie (-1 si le processus a été tué au délai)
   * @param output sortie standard et erreur, fusionnées
   * @param timedOut vrai si le processus ne s'est pas terminé seul
   */
  public record Result(int exitCode, String output, boolean timedOut) {}

  /**
   * Exécute le service.
   *
   * @param env variables d'environnement (seules transmises)
   * @param systemProperties propriétés système supplémentaires ({@code -Dnom=valeur})
   * @param timeoutSeconds délai au-delà duquel le processus est tué
   * @param args arguments
   * @return résultat
   */
  public static Result run(
      Map<String, String> env, List<String> systemProperties, long timeoutSeconds, String... args) {
    try {
      Path tmp = Files.createTempDirectory("att-child-");
      Path log = tmp.resolve("sortie.txt");
      List<String> command = new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      command.add("-Xmx256m");
      command.add("-Djava.io.tmpdir=" + tmp);
      command.add("-Dfile.encoding=UTF-8");
      command.add("-Dstdout.encoding=UTF-8");
      command.addAll(systemProperties);
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(MAIN);
      command.addAll(List.of(args));
      ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
      pb.redirectOutput(log.toFile());
      pb.environment().clear();
      pb.environment().putAll(env);
      Process p = pb.start();
      boolean done = p.waitFor(timeoutSeconds, TimeUnit.SECONDS);
      if (!done) {
        p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
      }
      String out = Files.readString(log, StandardCharsets.UTF_8);
      return new Result(done ? p.exitValue() : -1, out, !done);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

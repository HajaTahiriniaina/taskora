package com.taskora.notification.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Comme {@link ChildJvm}, mais avec des arguments de ligne de commande ({@code
 * --notification.verify=…}) : lance {@code NotificationServiceApplication.main} dans un processus
 * séparé, environnement <b>vide</b> complété par les seules variables données. Les ports du serveur
 * sont fixés à 0 par propriétés système : si la commande n'existe pas encore, le serveur démarre
 * sur un port libre et le processus est tué à l'échéance (rouge, sans collision de port).
 */
public final class VerifyJvm {
  private VerifyJvm() {}

  public static ChildJvm.Result run(Map<String, String> env, long timeoutSeconds, String... args) {
    try {
      Path tmp = Files.createTempDirectory("notif-verify-");
      Path log = tmp.resolve("sortie.txt");
      List<String> command = new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      command.add("-Xmx256m");
      command.add("-Djava.io.tmpdir=" + tmp);
      command.add("-Dfile.encoding=UTF-8");
      command.add("-Dstdout.encoding=UTF-8");
      command.add("-Dserver.port=0");
      command.add("-Dmanagement.server.port=0");
      command.add("-Dlogging.level.root=INFO");
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(ChildJvm.MAIN);
      command.addAll(List.of(args));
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
      return new ChildJvm.Result(done ? p.exitValue() : -1, out, !done);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

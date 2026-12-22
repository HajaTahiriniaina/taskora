package com.taskora.notification.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Comme {@link VerifyJvm}, mais la sortie standard et la sortie d'erreur sont capturées séparément
 * : la sortie de {@code --notification.vapid-fingerprint} est contrôlée ligne pour ligne.
 */
public final class FingerprintJvm {
  private FingerprintJvm() {}

  public record Result(int exitCode, String stdout, String stderr, boolean timedOut) {
    /** Les deux sorties, pour les contrôles de fuite. */
    public String all() {
      return stdout + "\n" + stderr;
    }
  }

  public static Result run(Map<String, String> env, long timeoutSeconds) {
    try {
      Path tmp = Files.createTempDirectory("notif-fingerprint-");
      Path out = tmp.resolve("sortie.txt");
      Path err = tmp.resolve("erreurs.txt");
      List<String> command =
          List.of(
              Path.of(System.getProperty("java.home"), "bin", "java").toString(),
              "-Xmx256m",
              "-Djava.io.tmpdir=" + tmp,
              "-Dfile.encoding=UTF-8",
              "-Dstdout.encoding=UTF-8",
              "-Dstderr.encoding=UTF-8",
              "-Dserver.port=0",
              "-Dmanagement.server.port=0",
              "-cp",
              System.getProperty("java.class.path"),
              ChildJvm.MAIN,
              "--notification.vapid-fingerprint");
      ProcessBuilder pb = new ProcessBuilder(command);
      pb.redirectOutput(out.toFile());
      pb.redirectError(err.toFile());
      pb.environment().clear();
      pb.environment().putAll(env);
      Process p = pb.start();
      boolean done = p.waitFor(Duration.ofSeconds(timeoutSeconds));
      if (!done) {
        p.destroyForcibly().waitFor(Duration.ofSeconds(10));
      }
      return new Result(
          done ? p.exitValue() : -1, Files.readString(out), Files.readString(err), !done);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

package com.taskora.attachment.adapter.in.cli;

import com.taskora.attachment.application.port.in.VerifyAttachmentInvariantsUseCase;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Commande {@code --attachment.verify=baseline|check} (A-ATT-15) : compte les invariants de la
 * migration en lecture seule. {@code baseline} écrit l'état initial (JSON de nombres), {@code
 * check} le relit. Codes de sortie : 0 vert, 2 compteur en hausse ou invariant absolu violé (outbox
 * {@code FAILED} ou {@code PENDING} depuis plus d'une minute), 1 erreur technique. La sortie et
 * l'état ne contiennent que des nombres : jamais une clé, un nom, une adresse ni un secret.
 */
public final class VerifyCommandRunner {
  /** Préfixe de l'argument de mode. */
  public static final String MODE_ARG = "--attachment.verify=";

  /** Préfixe de l'argument du fichier d'état. */
  public static final String FILE_ARG = "--attachment.verify.baseline-file=";

  private static final String BASELINE = "baseline";
  private static final String CHECK = "check";
  private static final int VERSION = 1;
  private static final String NOT_MEASURED = "V-ATT3=non mesuré";
  private static final Set<String> ABSOLUTE =
      Set.of("V-ATT5.outbox_pending_1min", "V-ATT5.outbox_failed");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /**
   * Demande analysée de la ligne de commande.
   *
   * @param baseline vrai pour {@code baseline}, faux pour {@code check}
   * @param file fichier d'état
   */
  public record Request(boolean baseline, Path file) {}

  private final VerifyAttachmentInvariantsUseCase invariants;
  private final PrintStream out;

  /**
   * Crée la commande.
   *
   * @param invariants compteurs d'invariants
   * @param out sortie standard
   */
  public VerifyCommandRunner(VerifyAttachmentInvariantsUseCase invariants, PrintStream out) {
    this.invariants = invariants;
    this.out = out;
  }

  /**
   * Indique si la commande est demandée.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #MODE_ARG} est présent
   */
  public static boolean requested(String... args) {
    for (String arg : args) {
      if (arg.startsWith(MODE_ARG)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Analyse la ligne de commande.
   *
   * @param args arguments de {@code main}
   * @return demande, ou {@code null} si le mode est inconnu ou le fichier d'état absent
   */
  public static @Nullable Request parse(String... args) {
    String mode = null;
    String file = null;
    for (String arg : args) {
      if (arg.startsWith(MODE_ARG)) {
        mode = arg.substring(MODE_ARG.length());
      } else if (arg.startsWith(FILE_ARG)) {
        file = arg.substring(FILE_ARG.length());
      }
    }
    if (file == null || file.isEmpty() || !(BASELINE.equals(mode) || CHECK.equals(mode))) {
      return null;
    }
    return new Request(BASELINE.equals(mode), Path.of(file));
  }

  /**
   * Exécute la commande.
   *
   * @param request demande analysée
   * @return code de sortie (0, 1 ou 2)
   */
  public int run(Request request) {
    try {
      Map<String, Long> reference = request.baseline() ? Map.of() : read(request.file());
      Map<String, Long> now = invariants.counters();
      print(now);
      if (request.baseline()) {
        write(request.file(), now);
        return 0;
      }
      return violated(reference, now) ? 2 : 0;
    } catch (IOException | RuntimeException e) {
      out.println("attachment.verify : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  private void print(Map<String, Long> counters) {
    counters.forEach((name, value) -> out.println(name + "=" + value));
    out.println(NOT_MEASURED);
  }

  private static boolean violated(Map<String, Long> reference, Map<String, Long> now) {
    for (Map.Entry<String, Long> entry : now.entrySet()) {
      long value = entry.getValue();
      if (ABSOLUTE.contains(entry.getKey())
          ? value > 0
          : value > reference.getOrDefault(entry.getKey(), 0L)) {
        return true;
      }
    }
    return false;
  }

  private static Map<String, Long> read(Path file) throws IOException {
    JsonNode root = JSON.readTree(Files.readString(file));
    JsonNode counters = root.path("counters");
    if (root.path("version").asInt(0) != VERSION || !counters.isObject()) {
      throw new IOException("état illisible");
    }
    Map<String, Long> values = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> field : counters.properties()) {
      if (!field.getValue().isIntegralNumber()) {
        throw new IOException("état illisible");
      }
      values.put(field.getKey(), field.getValue().asLong());
    }
    return values;
  }

  /** Écriture atomique : fichier voisin puis renommage. */
  private static void write(Path file, Map<String, Long> counters) throws IOException {
    Map<String, Object> state = new LinkedHashMap<>();
    state.put("version", VERSION);
    state.put("counters", counters);
    Path absolute = file.toAbsolutePath();
    Path parent = Objects.requireNonNullElse(absolute.getParent(), Path.of("."));
    Path temp = Files.createTempFile(parent, "attachment-verify-", ".tmp");
    try {
      Files.writeString(temp, JSON.writeValueAsString(state));
      Files.move(
          temp, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}

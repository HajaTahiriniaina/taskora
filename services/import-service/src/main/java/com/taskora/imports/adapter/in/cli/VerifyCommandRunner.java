package com.taskora.imports.adapter.in.cli;

import com.taskora.imports.application.port.in.VerifyImportInvariantsUseCase;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Commande {@code --import.verify=baseline|check} (I-ADR-13, sur le modèle d'A-ATT-15). {@code
 * baseline} écrit l'état initial (JSON de nombres), {@code check} le relit. Codes de sortie : 0
 * vert, 2 compteur en hausse, 1 erreur technique. La sortie et l'état ne contiennent que des
 * nombres.
 */
public final class VerifyCommandRunner {
  private static final int VERSION = 1;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final VerifyImportInvariantsUseCase invariants;
  private final PrintStream out;

  /**
   * Crée la commande.
   *
   * @param invariants compteurs d'invariants
   * @param out sortie standard
   */
  public VerifyCommandRunner(VerifyImportInvariantsUseCase invariants, PrintStream out) {
    this.invariants = invariants;
    this.out = out;
  }

  /**
   * Exécute la commande.
   *
   * @param baseline vrai pour {@code baseline}, faux pour {@code check}
   * @param file fichier d'état
   * @return code de sortie (0, 1 ou 2)
   */
  public int run(boolean baseline, String file) {
    try {
      Path state = Path.of(file);
      Map<String, Long> reference = baseline ? Map.of() : read(state);
      Map<String, Long> now = invariants.counters();
      now.forEach((name, value) -> out.println(name + "=" + value));
      if (baseline) {
        write(state, now);
        return 0;
      }
      return increased(reference, now) ? 2 : 0;
    } catch (IOException | RuntimeException e) {
      out.println("import.verify : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  private static boolean increased(Map<String, Long> reference, Map<String, Long> now)
      throws IOException {
    boolean increased = false;
    for (Map.Entry<String, Long> entry : now.entrySet()) {
      Long before = reference.get(entry.getKey());
      if (before == null) {
        throw new IOException("état incomplet");
      }
      increased |= entry.getValue() > before;
    }
    return increased;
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
    Path temp = Files.createTempFile(parent, "import-verify-", ".tmp");
    try {
      Files.writeString(temp, JSON.writeValueAsString(state));
      Files.move(
          temp, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}

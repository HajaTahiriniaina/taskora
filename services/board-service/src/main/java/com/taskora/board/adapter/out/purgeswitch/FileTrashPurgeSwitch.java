package com.taskora.board.adapter.out.purgeswitch;

import com.taskora.board.application.port.out.PurgeSwitchState;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lecture du fichier d'amonts de {@code web} (B-ADR-17 point 6) : exactement une ligne conforme à
 * {@code ^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$}, sinon {@code UNREADABLE}
 * (inactif, sûr par défaut : une purge en retard est sans effet, deux purges simultanées sont
 * exclues). Le fichier est relu à chaque appel, sans cache. Le paquet s'appelle {@code purgeswitch}
 * : {@code switch} est un mot réservé de Java et ne peut pas nommer un paquet ({@code
 * adapter.out.switch} de B-ADR-17).
 */
public class FileTrashPurgeSwitch implements TrashPurgeSwitchPort {
  private static final String VARIABLE = "trash_purge_owner";
  private static final Pattern LINE =
      Pattern.compile("^map \"\" \\$trash_purge_owner \\{ default \"(api|board|none)\"; \\}$");

  private final Path file;

  /**
   * Crée la lecture.
   *
   * @param file fichier d'amonts ({@code board.purge.switch-file})
   */
  public FileTrashPurgeSwitch(Path file) {
    this.file = file;
  }

  @Override
  public PurgeSwitchState read() {
    List<String> lines;
    try {
      lines = Files.readAllLines(file);
    } catch (IOException | UncheckedIOException | SecurityException e) {
      return PurgeSwitchState.UNREADABLE;
    }
    PurgeSwitchState found = PurgeSwitchState.UNREADABLE;
    int mentions = 0;
    for (String line : lines) {
      if (!line.contains(VARIABLE)) {
        continue;
      }
      mentions++;
      Matcher matcher = LINE.matcher(line);
      if (matcher.matches()) {
        found = state(String.valueOf(matcher.group(1)));
      }
    }
    // Une seule ligne parle de la variable, et elle est conforme.
    return mentions == 1 ? found : PurgeSwitchState.UNREADABLE;
  }

  private static PurgeSwitchState state(String owner) {
    return switch (owner) {
      case "api" -> PurgeSwitchState.API;
      case "board" -> PurgeSwitchState.BOARD;
      default -> PurgeSwitchState.NONE;
    };
  }
}

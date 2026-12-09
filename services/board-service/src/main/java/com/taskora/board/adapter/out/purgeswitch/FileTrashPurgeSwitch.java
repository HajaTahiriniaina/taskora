package com.taskora.board.adapter.out.purgeswitch;

import com.taskora.board.application.port.out.PurgeSwitchState;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import java.nio.file.Path;

/**
 * Lecture du fichier d'amonts de {@code web} (B-ADR-17 point 6) : exactement une ligne conforme à
 * {@code ^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$}, sinon {@code UNREADABLE}
 * (inactif). Squelette. Le paquet s'appelle {@code purgeswitch} : {@code switch} est un mot réservé
 * de Java et ne peut pas nommer un paquet ({@code adapter.out.switch} de B-ADR-17).
 */
public class FileTrashPurgeSwitch implements TrashPurgeSwitchPort {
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}

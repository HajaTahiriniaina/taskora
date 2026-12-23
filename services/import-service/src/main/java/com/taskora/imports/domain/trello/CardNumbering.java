package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportValidationException;
import java.util.HashSet;
import java.util.Set;

/** Numéros de carte (IF7, E14) : ceux de Trello, et le numéro libre suivant sinon (EI3). */
final class CardNumbering {
  private final Set<Integer> used = new HashSet<>();
  private int last;

  /**
   * Prépare la numérotation.
   *
   * @param highest plus grand {@code idShort} de l'export
   */
  CardNumbering(int highest) {
    this.last = highest;
  }

  /** Numéro d'une carte dont l'export donne {@code idShort} (0 si absent). */
  int assign(int idShort) {
    if (idShort != 0 && used.add(idShort)) {
      return idShort;
    }
    if (last == Integer.MAX_VALUE) {
      throw ImportValidationException.notAnExport();
    }
    used.add(++last);
    return last;
  }

  /** Plus grand numéro attribué ({@code card_seq}). */
  int highest() {
    return last;
  }
}

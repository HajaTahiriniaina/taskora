package com.taskora.imports.adapter.out.persistence;

import java.util.Collections;

/** Marqueurs d'une liste {@code IN (…)} : jamais de valeur dans le texte SQL. */
final class Placeholders {
  private Placeholders() {}

  static String list(int size) {
    return String.join(", ", Collections.nCopies(size, "?"));
  }
}

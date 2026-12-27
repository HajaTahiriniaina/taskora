package com.taskora.board.domain.model;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Section « Pièces jointes restées sur Trello » d'une description, texte de {@code
 * TrelloFileTransfer::abandon}, idempotente par contenu (spec d'import §3.6 points 3 et 4).
 */
public final class LeftOnTrelloSection {
  private static final String TITLE = "Pièces jointes restées sur Trello :";

  private LeftOnTrelloSection() {}

  /**
   * Description complétée des liens qui n'y sont pas encore.
   *
   * @param description description actuelle, ou {@code null}
   * @param links liens de la carte, dans l'ordre reçu
   * @return nouvelle description, ou vide s'il n'y a rien à ajouter
   */
  public static Optional<String> append(@Nullable String description, List<TrelloLink> links) {
    String text = description == null ? "" : PhpString.trim(description);
    String lines = "\n" + text.replace("\r\n", "\n") + "\n";
    Set<String> added = new LinkedHashSet<>();
    for (TrelloLink link : links) {
      String line = "- [" + link.name() + "](" + link.url() + ")";
      if (!lines.contains("\n" + line.replace("\r\n", "\n") + "\n")) {
        added.add(line);
      }
    }
    if (added.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(prefix(text) + join(added));
  }

  private static String prefix(String text) {
    if (text.isEmpty()) {
      return TITLE + "\n";
    }
    return endsWithSection(text) ? text + "\n" : text + "\n\n---\n" + TITLE + "\n";
  }

  private static String join(Collection<String> lines) {
    return String.join("\n", lines);
  }

  /** La description finit par le titre suivi seulement de lignes de liens. */
  private static boolean endsWithSection(String text) {
    int end = text.length();
    while (end > 0) {
      int start = text.lastIndexOf('\n', end - 1) + 1;
      String line = PhpString.trim(text.substring(start, end));
      if (!line.startsWith("- [")) {
        return TITLE.equals(line);
      }
      end = start - 1;
    }
    return false;
  }
}

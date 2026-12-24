package com.taskora.attachment.application.port.out;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Cartes et commentaires touchés par une copie Trello. */
public interface ImportCardPort {
  /** Textes réécrits, dans l'ordre des verrous : descriptions puis commentaires. */
  enum Text {
    /** {@code card.description}. */
    DESCRIPTION,
    /** {@code comment.content}. */
    COMMENT
  }

  /**
   * Vrai si la carte appartient au tableau, corbeille et archives comprises.
   *
   * @param cardId carte
   * @param boardId tableau
   * @return appartenance
   */
  boolean cardBelongsTo(int cardId, int boardId);

  /**
   * Pose la couverture d'une carte qui n'en a pas et retire sa couleur.
   *
   * @param cardId carte
   * @param attachmentId image
   */
  void setCoverIfAbsent(int cardId, int attachmentId);

  /**
   * Identifiants, croissants, des textes du tableau qui citent un fragment.
   *
   * @param text nature du texte
   * @param boardId tableau
   * @param fragment fragment cherché
   * @param afterId borne exclue
   * @param limit nombre maximal
   * @return identifiants
   */
  List<Integer> idsCiting(Text text, int boardId, String fragment, int afterId, int limit);

  /**
   * Lit un texte en verrouillant sa ligne.
   *
   * @param text nature
   * @param id ligne
   * @return texte, ou nul si la ligne ou le texte n'existe plus
   */
  @Nullable String lock(Text text, int id);

  /**
   * Réécrit un texte.
   *
   * @param text nature
   * @param id ligne
   * @param value nouveau texte
   */
  void update(Text text, int id, String value);
}

package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.LabelId;
import com.taskora.board.domain.model.ListId;
import java.util.regex.Pattern;

/**
 * Identifiant de chemin (E12) : entier décimal strictement positif tenant dans un {@code int} ;
 * sinon 404 {@code Ressource introuvable.}, après l'authentification.
 */
public final class PathIdConverter {
  /** Entier décimal sans signe ni zéro initial, au plus 10 chiffres. */
  private static final Pattern DIGITS = Pattern.compile("[1-9][0-9]{0,9}");

  private PathIdConverter() {}

  /**
   * Convertit un segment de chemin.
   *
   * @param segment segment brut ({@code abc}, {@code 0}, {@code -1}, {@code 99999999999} refusés)
   * @return identifiant
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static int parse(String segment) {
    if (!DIGITS.matcher(segment).matches() || Long.parseLong(segment) > Integer.MAX_VALUE) {
      throw new ResourceNotFoundException();
    }
    return Integer.parseInt(segment);
  }

  /**
   * Identifiant de carte d'un segment de chemin.
   *
   * @param segment segment brut
   * @return carte
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static CardId card(String segment) {
    return new CardId(parse(segment));
  }

  /**
   * Identifiant de liste d'un segment de chemin.
   *
   * @param segment segment brut
   * @return liste
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static ListId list(String segment) {
    return new ListId(parse(segment));
  }

  /**
   * Identifiant de tableau d'un segment de chemin.
   *
   * @param segment segment brut
   * @return tableau
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static BoardId board(String segment) {
    return new BoardId(parse(segment));
  }

  /**
   * Identifiant d'étiquette d'un segment de chemin.
   *
   * @param segment segment brut
   * @return étiquette
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static LabelId label(String segment) {
    return new LabelId(parse(segment));
  }

  /**
   * Identifiant de champ personnalisé d'un segment de chemin.
   *
   * @param segment segment brut
   * @return champ
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static CustomFieldId customField(String segment) {
    return new CustomFieldId(parse(segment));
  }

  /**
   * Identifiant d'élément de checklist d'un segment de chemin.
   *
   * @param segment segment brut
   * @return élément
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static ChecklistItemId checklistItem(String segment) {
    return new ChecklistItemId(parse(segment));
  }

  /**
   * Identifiant de commentaire d'un segment de chemin (E12, T4).
   *
   * @param segment segment brut
   * @return commentaire
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException segment refusé
   */
  public static CommentId comment(String segment) {
    return new CommentId(parse(segment));
  }
}

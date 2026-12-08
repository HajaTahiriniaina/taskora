package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.LabelView;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.LabelId;
import java.util.Optional;

/** Écritures des étiquettes du tableau ({@code taskora.label}, T3, B-ADR-15). */
public interface LabelCommandPort {

  /**
   * Insère une étiquette.
   *
   * @param board tableau
   * @param name nom (déjà normalisé)
   * @param color couleur (déjà contrôlée)
   * @return identifiant attribué
   */
  LabelId insert(BoardId board, String name, String color);

  /**
   * Verrouille l'étiquette ({@code FOR UPDATE}) et la relit.
   *
   * @param label étiquette
   * @return étiquette, ou vide si elle a disparu
   */
  Optional<LabelView> lock(LabelId label);

  /**
   * Écrit le nom et la couleur.
   *
   * @param label étiquette verrouillée
   * @param name nom
   * @param color couleur
   */
  void update(LabelId label, String name, String color);

  /**
   * Retire l'étiquette de toutes les cartes ({@code card_label}), puis la supprime.
   *
   * @param label étiquette verrouillée
   */
  void delete(LabelId label);
}

package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.CustomFieldView;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CustomFieldId;
import java.util.Optional;
import java.util.OptionalInt;

/** Écritures des champs personnalisés ({@code taskora.custom_field}, T3, B-ADR-15). */
public interface CustomFieldCommandPort {

  /**
   * Verrouille la ligne du tableau ({@code SELECT id FROM board WHERE id = ? FOR UPDATE}) :
   * sérialise les créations de champs (E25 corrigé).
   *
   * @param board tableau
   * @return vrai si le tableau existe
   */
  boolean lockBoard(BoardId board);

  /**
   * Plus grande position des champs du tableau (lecture faite sous le verrou du tableau).
   *
   * @param board tableau
   * @return position maximale, ou vide sans champ
   */
  OptionalInt maxPosition(BoardId board);

  /**
   * Insère un champ (l'identifiant de {@code field} est ignoré).
   *
   * @param board tableau
   * @param field nom, type, options (texte JSON, R5), affichage et position
   * @return identifiant attribué
   */
  CustomFieldId insert(BoardId board, CustomFieldView field);

  /**
   * Verrouille le champ ({@code FOR UPDATE}) et le relit.
   *
   * @param field champ
   * @return champ, ou vide s'il a disparu
   */
  Optional<CustomFieldView> lock(CustomFieldId field);

  /**
   * Écrit le nom, les options et l'affichage (le type et la position ne changent pas).
   *
   * @param field champ verrouillé, avec ses nouvelles valeurs
   */
  void update(CustomFieldView field);

  /**
   * Supprime le champ ; ses valeurs partent par la cascade InnoDB.
   *
   * @param field champ verrouillé
   */
  void delete(CustomFieldId field);
}

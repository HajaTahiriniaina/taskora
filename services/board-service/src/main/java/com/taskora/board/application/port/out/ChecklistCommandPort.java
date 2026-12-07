package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import java.util.Optional;
import java.util.OptionalInt;

/** Écritures des éléments de checklist ({@code taskora.checklist_item}, T3, B-ADR-15). */
public interface ChecklistCommandPort {

  /**
   * Élément relu sous verrou.
   *
   * @param id élément
   * @param card carte
   * @param content contenu
   * @param done fait
   * @param position position
   */
  record ItemState(ChecklistItemId id, CardId card, String content, boolean done, int position) {}

  /**
   * Verrouille la carte ({@code FOR UPDATE}) : sérialise les ajouts (E25 corrigé).
   *
   * @param card carte
   * @return vrai si la carte existe encore
   */
  boolean lockCard(CardId card);

  /**
   * Plus grande position des éléments de la carte (lecture faite sous le verrou de la carte).
   *
   * @param card carte
   * @return position maximale, ou vide sans élément
   */
  OptionalInt maxPosition(CardId card);

  /**
   * Insère un élément non fait.
   *
   * @param card carte
   * @param content contenu
   * @param position position
   * @return identifiant attribué
   */
  ChecklistItemId insert(CardId card, String content, int position);

  /**
   * Verrouille l'élément ({@code FOR UPDATE}) et le relit.
   *
   * @param item élément
   * @return état, ou vide s'il a disparu
   */
  Optional<ItemState> lock(ChecklistItemId item);

  /**
   * Coche ou décoche.
   *
   * @param item élément verrouillé
   * @param done nouvel état
   */
  void setDone(ChecklistItemId item, boolean done);

  /**
   * Renomme.
   *
   * @param item élément verrouillé
   * @param content nouveau contenu
   */
  void setContent(ChecklistItemId item, String content);

  /**
   * Supprime.
   *
   * @param item élément verrouillé
   */
  void delete(ChecklistItemId item);
}

package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;

/**
 * Modification d'une carte (SC-CARD-005, 010, 013 à 018, 041 à 043 ; opération {@code updateCard}).
 */
public interface UpdateCardUseCase {

  /**
   * Modifie les champs présents dans le corps : titre, description, échéance, achèvement, couleur
   * ou image de couverture, priorité, étiquettes. Politique d'accès d'abord, puis analyse du corps
   * et toutes les validations, <b>avant</b> toute écriture ; historique et notification {@code
   * card_due} écrits dans la même transaction.
   *
   * @param caller appelant
   * @param card carte
   * @param rawBody octets du corps ({@code {}} s'il est vide)
   * @return fiche de la carte après modification
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre
   *     ({@code Ressource introuvable.}) ou dans la corbeille ({@code Cet élément est dans la
   *     corbeille.})
   * @throws com.taskora.board.domain.exception.ValidationException corps ou champ invalide
   */
  CardDetailView update(UserId caller, CardId card, byte[] rawBody);
}

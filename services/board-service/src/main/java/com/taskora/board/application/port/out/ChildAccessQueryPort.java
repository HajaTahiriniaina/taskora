package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.LabelId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;
import com.taskora.board.domain.policy.CommentAccessView;

/**
 * Chargement des données d'accès à une ressource enfant par <b>une seule</b> requête (B-ADR-3
 * points 1 et 7) : le même nombre de requêtes pour une ressource inexistante et pour celle d'un
 * tableau dont l'appelant n'est pas membre.
 */
public interface ChildAccessQueryPort {

  /**
   * Accès d'un appelant à une carte.
   *
   * @param card carte
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si la carte n'existe pas)
   */
  ChildAccessView card(CardId card, UserId caller);

  /**
   * Accès d'un appelant à une liste.
   *
   * @param list liste
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si la liste n'existe pas)
   */
  ChildAccessView list(ListId list, UserId caller);

  /**
   * Accès d'un appelant à une étiquette (enfant rattaché au tableau : seule la corbeille du tableau
   * est renseignée).
   *
   * @param label étiquette
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si l'étiquette n'existe pas)
   */
  ChildAccessView label(LabelId label, UserId caller);

  /**
   * Accès d'un appelant à un champ personnalisé (enfant rattaché au tableau).
   *
   * @param field champ
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si le champ n'existe pas)
   */
  ChildAccessView customField(CustomFieldId field, UserId caller);

  /**
   * Accès d'un appelant à un élément de checklist : indicateurs de sa carte (corbeille, archive),
   * de sa liste et de son tableau.
   *
   * @param item élément
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si l'élément n'existe pas)
   */
  ChildAccessView checklistItem(ChecklistItemId item, UserId caller);

  /**
   * Accès d'un appelant à un commentaire (T4) : indicateurs de sa carte, de sa liste et de son
   * tableau, adhésion de l'appelant, auteur et carte du commentaire, par une seule requête.
   *
   * @param comment commentaire
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} et auteur {@code null} si le commentaire
   *     n'existe pas)
   */
  default CommentAccessView comment(CommentId comment, UserId caller) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Ordres JDBC de la purge, exécutés <b>dans</b> la transaction de {@code UnitOfWorkPort} : verrous
 * dans l'ordre global (tableau, liste, carte), relecture sous verrou, lecture des clés, couvertures
 * détachées, suppression (cascades InnoDB).
 */
public interface TrashPurgeCommandPort {

  /**
   * Élément verrouillé et relu.
   *
   * @param target nature
   * @param id identifiant
   * @param boardId tableau
   * @param boardInTrash le tableau est dans la corbeille
   */
  record LockedItem(PurgeTarget target, int id, int boardId, boolean boardInTrash) {}

  /**
   * Éléments emportés par la suppression.
   *
   * @param lists listes emportées
   * @param cards cartes emportées
   */
  record Removed(int lists, int cards) {}

  /**
   * Verrouille l'élément et relit {@code deleted_at}.
   *
   * @param target nature
   * @param id identifiant
   * @param mode façon de purger
   * @param bound seuil (mode {@code SCHEDULE})
   * @return l'élément, ou vide s'il a disparu, été restauré ou n'est plus échu
   */
  Optional<LockedItem> lock(PurgeTarget target, int id, PurgeMode mode, LocalDateTime bound);

  /**
   * Clés de toutes les pièces jointes des cartes emportées (E30), par id croissant.
   *
   * @param item élément verrouillé
   * @return lignes
   */
  List<AttachmentFileKeys> readKeys(LockedItem item);

  /**
   * Textes riches emportés qui peuvent citer un fichier : description du tableau, descriptions des
   * cartes, puis commentaires, par id croissant.
   *
   * @param item élément verrouillé
   * @return textes
   */
  List<String> readTexts(LockedItem item);

  /**
   * Détache les couvertures puis supprime l'élément.
   *
   * @param item élément verrouillé
   * @return listes et cartes emportées (lues avant la suppression)
   */
  Removed delete(LockedItem item);
}

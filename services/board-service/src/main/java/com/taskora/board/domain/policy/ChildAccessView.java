package com.taskora.board.domain.policy;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.Role;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Données d'accès à une ressource enfant (liste ou carte), chargées par une seule requête (B-ADR-3
 * points 1 et 7) : la ressource, sa liste, son tableau et l'adhésion de l'appelant.
 *
 * <p>Pour une <b>carte</b> : {@code trashed} et {@code archived} sont ceux de la carte, {@code
 * listTrashed} et {@code listArchived} ceux de sa liste. Pour une <b>liste</b> : {@code trashed} =
 * {@code listTrashed} et {@code archived} = {@code listArchived} (la liste elle-même).
 *
 * @param exists la ressource existe
 * @param boardId tableau de la ressource, ou {@code null} si elle n'existe pas
 * @param callerRole rôle de l'appelant dans ce tableau, ou {@code null} s'il n'est pas membre
 * @param trashed la ressource est elle-même dans la corbeille
 * @param archived la ressource est elle-même archivée
 * @param listTrashed la liste de la ressource est dans la corbeille
 * @param listArchived la liste de la ressource est archivée
 * @param boardTrashed le tableau est dans la corbeille
 */
public record ChildAccessView(
    boolean exists,
    @Nullable BoardId boardId,
    @Nullable Role callerRole,
    boolean trashed,
    boolean archived,
    boolean listTrashed,
    boolean listArchived,
    boolean boardTrashed) {

  /**
   * Ressource inexistante.
   *
   * @return vue d'une ressource absente
   */
  public static ChildAccessView missing() {
    return new ChildAccessView(false, null, null, false, false, false, false, false);
  }

  /**
   * Dans la corbeille de quelque façon que ce soit : elle-même, sa liste ou son tableau (comme
   * {@code Trash::isTrashed} de Symfony).
   *
   * @return vrai si la ressource est invisible tant qu'elle n'est pas restaurée
   */
  public boolean inTrash() {
    return trashed || listTrashed || boardTrashed;
  }
}

package com.taskora.board.domain.model;

import java.util.Comparator;
import java.util.OptionalInt;

/**
 * Positions des éléments de checklist et des champs personnalisés (E25 corrigé, B-ADR-15) : un
 * nouvel élément va en {@code max(position) + 1} (0 si aucun) ; lecture triée par {@code (position,
 * id)}, ordre stable malgré les doublons hérités.
 */
public final class ChildPositions {

  /**
   * Élément positionné.
   *
   * @param id identifiant
   * @param position position (doublons hérités permis)
   */
  public record Positioned(int id, int position) {}

  /** Ordre de lecture : position, puis id. */
  public static final Comparator<Positioned> ORDER =
      Comparator.comparingInt(Positioned::position).thenComparingInt(Positioned::id);

  private ChildPositions() {}

  /**
   * Position d'un nouvel élément.
   *
   * @param currentMax plus grande position existante (vide si aucun élément)
   * @return {@code max + 1}, ou 0
   */
  public static int next(OptionalInt currentMax) {
    return currentMax.isPresent() ? currentMax.getAsInt() + 1 : 0;
  }
}

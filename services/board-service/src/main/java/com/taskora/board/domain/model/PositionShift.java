package com.taskora.board.domain.model;

import java.util.Optional;

/**
 * Algorithme de décalage des positions de cartes (B-ADR-4 §2, SC-CARD-006, 007, 033) : Java pur,
 * sans accès aux données. Les positions sont celles des cartes <b>ouvertes</b> (ni archivées ni
 * dans la corbeille) d'une liste : {@code 0..n-1}, contiguës (V1).
 *
 * <p>Un {@link Shift} décale d'un seul {@code UPDATE} groupé toutes les cartes ouvertes d'une liste
 * dont la position est dans {@code [from, to]}, <b>autres que la carte déplacée</b> ; les positions
 * sont celles d'avant l'opération. Un déplacement produit au plus deux décalages (liste source,
 * liste cible) ; dans la même liste, un seul. Les formules sont celles de {@code
 * CardController::move} de Symfony (la position courante n'est pas contrôlée : une liste dont les
 * positions héritées sont en doublon est décalée comme Symfony le ferait).
 */
public final class PositionShift {
  /**
   * Borne haute « sans limite » d'un {@link Shift} : toutes les positions à partir de {@code from}.
   */
  public static final int OPEN_ENDED = Integer.MAX_VALUE;

  private PositionShift() {}

  /**
   * Décalage groupé : les cartes dont la position est dans {@code [from, to]} (bornes incluses)
   * reçoivent {@code position + delta}.
   *
   * @param from première position touchée
   * @param to dernière position touchée, {@link #OPEN_ENDED} pour « jusqu'au bas de la liste »
   * @param delta {@code -1} (remonter) ou {@code +1} (descendre)
   */
  public record Shift(int from, int to, int delta) {}

  /**
   * Résultat d'un déplacement.
   *
   * @param finalPosition position de la carte déplacée après l'opération (déjà bornée)
   * @param inSourceList décalage à appliquer dans la liste de départ (dans la même liste : le seul
   *     décalage) ; vide s'il n'y a rien à décaler
   * @param inTargetList décalage à appliquer dans la liste d'arrivée ; toujours vide pour un
   *     déplacement dans la même liste ; vide si la carte est ajoutée en bas de la cible
   */
  public record Move(
      int finalPosition, Optional<Shift> inSourceList, Optional<Shift> inTargetList) {}

  /**
   * Déplacement dans la même liste. La position demandée est bornée à {@code [0, openCount - 1]}.
   * Même position finale : aucun décalage.
   *
   * @param openCount nombre de cartes ouvertes de la liste, carte déplacée comprise (au moins 1)
   * @param current position actuelle de la carte, dans {@code [0, openCount - 1]}
   * @param requested position demandée, après conversion {@code (int)} (peut être négative ou trop
   *     grande)
   * @return la position finale et le décalage
   */
  public static Move withinList(int openCount, int current, int requested) {
    int target = Math.max(0, Math.min(requested, openCount - 1));
    if (target > current) {
      // La carte descend : celles qui étaient entre son ancienne et sa nouvelle place remontent.
      return new Move(target, Optional.of(new Shift(current + 1, target, -1)), Optional.empty());
    }
    if (target < current) {
      // La carte monte : celles qui étaient entre sa nouvelle et son ancienne place descendent.
      return new Move(target, Optional.of(new Shift(target, current - 1, 1)), Optional.empty());
    }
    return new Move(target, Optional.empty(), Optional.empty());
  }

  /**
   * Déplacement vers une autre liste. La position demandée est bornée à {@code [0,
   * targetOpenCount]} (la valeur {@code targetOpenCount} place la carte en bas). La liste de départ
   * se resserre ; la liste d'arrivée s'ouvre à la place de la carte, sauf en bas.
   *
   * @param current position actuelle de la carte dans sa liste de départ
   * @param targetOpenCount nombre de cartes ouvertes de la liste d'arrivée
   * @param requested position demandée, après conversion {@code (int)}
   * @return la position finale et les décalages des deux listes
   */
  public static Move toOtherList(int current, int targetOpenCount, int requested) {
    int target = Math.max(0, Math.min(requested, targetOpenCount));
    Optional<Shift> opened =
        target < targetOpenCount ? Optional.of(new Shift(target, OPEN_ENDED, 1)) : Optional.empty();
    return new Move(target, Optional.of(closeGap(current)), opened);
  }

  /**
   * Décalage de resserrement quand une carte ouverte quitte sa liste (archivage, corbeille) : les
   * cartes qui la suivaient remontent d'un cran.
   *
   * @param removedPosition position de la carte retirée
   * @return {@code Shift(removedPosition + 1, OPEN_ENDED, -1)}
   */
  public static Shift closeGap(int removedPosition) {
    return new Shift(removedPosition + 1, OPEN_ENDED, -1);
  }

  /**
   * Position d'une carte ajoutée ou restaurée en bas de liste (création, restauration d'archive ou
   * de corbeille) : le nombre de cartes ouvertes.
   *
   * @param openCount nombre de cartes ouvertes avant l'ajout
   * @return la position de la nouvelle carte
   */
  public static int appendPosition(int openCount) {
    return openCount;
  }
}

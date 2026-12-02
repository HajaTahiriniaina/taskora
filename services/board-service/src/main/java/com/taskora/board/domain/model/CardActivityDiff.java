package com.taskora.board.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Différentiel d'historique d'un {@code PATCH /api/cards/{id}} ({@code CardController::logChanges}
 * de Symfony, E26 : aucune entrée si la valeur est identique). Fonction pure : instantané avant,
 * instantané après, entrées à écrire dans l'ordre de Symfony (titre, description, échéance,
 * achèvement, couverture image, couverture couleur, priorité, étiquettes ajoutées, étiquettes
 * retirées).
 *
 * <p>Squelette (BackTesteur) : corps à écrire par BackCodeur.
 */
public final class CardActivityDiff {
  private CardActivityDiff() {}

  /**
   * Pièce jointe servant de couverture.
   *
   * @param id identifiant
   * @param name nom du fichier (donnée de l'entrée {@code cover_set {image}})
   */
  public record CoverImage(int id, String name) {}

  /**
   * Étiquette d'une carte.
   *
   * @param id identifiant
   * @param name nom au moment de l'action
   * @param color couleur au moment de l'action
   */
  public record LabelSnapshot(int id, String name, String color) {}

  /**
   * Instantané des champs suivis d'une carte.
   *
   * @param title titre
   * @param description description nettoyée
   * @param dueDate échéance (instant), ou {@code null}
   * @param completed achevée
   * @param cover couleur de couverture, ou {@code null}
   * @param priority priorité
   * @param coverImage image de couverture, ou {@code null}
   * @param labels étiquettes, dans l'ordre où la carte les porte
   */
  public record CardSnapshot(
      String title,
      @Nullable String description,
      @Nullable Instant dueDate,
      boolean completed,
      @Nullable String cover,
      String priority,
      @Nullable CoverImage coverImage,
      List<LabelSnapshot> labels) {}

  /**
   * Entrée d'historique à écrire.
   *
   * @param type type ({@code renamed}, {@code due_set}…)
   * @param data données dans l'ordre d'écriture ; vide = entrée sans donnée (encodée {@code []})
   */
  public record Entry(String type, Map<String, @Nullable Object> data) {}

  /**
   * Calcule les entrées d'historique.
   *
   * @param before état avant la modification
   * @param after état après la modification
   * @return entrées dans l'ordre d'écriture
   */
  public static List<Entry> diff(CardSnapshot before, CardSnapshot after) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

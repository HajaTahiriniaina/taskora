package com.taskora.board.domain.model;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Différentiel d'historique d'un {@code PATCH /api/cards/{id}} ({@code CardController::logChanges}
 * de Symfony, E26 : aucune entrée si la valeur est identique). Fonction pure : instantané avant,
 * instantané après, entrées à écrire dans l'ordre de Symfony (titre, description, échéance,
 * achèvement, couverture image, couverture couleur, priorité, étiquettes ajoutées, étiquettes
 * retirées).
 */
public final class CardActivityDiff {
  private static final DateTimeFormatter ATOM =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");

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
    List<Entry> out = new ArrayList<>();
    if (!before.title().equals(after.title())) {
      out.add(entry("renamed", "from", before.title(), "to", after.title()));
    }
    if (!Objects.equals(before.description(), after.description())) {
      out.add(entry("description"));
    }
    Instant due = after.dueDate();
    if (!Objects.equals(seconds(before.dueDate()), seconds(due))) {
      out.add(
          due == null
              ? entry("due_removed")
              : entry("due_set", "due", ATOM.format(due.atOffset(ZoneOffset.UTC))));
    }
    if (before.completed() != after.completed()) {
      out.add(entry(after.completed() ? "completed" : "reopened"));
    }
    coverEntries(before, after, out);
    if (!before.priority().equals(after.priority())) {
      out.add(entry("priority", "to", after.priority()));
    }
    labelEntries(before, after, out);
    return out;
  }

  private static void coverEntries(CardSnapshot before, CardSnapshot after, List<Entry> out) {
    boolean imageChanged = !Objects.equals(imageId(before), imageId(after));
    boolean hasColor = isTruthy(after.cover());
    CoverImage image = after.coverImage();
    if (imageChanged) {
      if (image != null) {
        out.add(entry("cover_set", "image", image.name()));
      } else if (!hasColor) {
        out.add(entry("cover_removed"));
      }
    }
    if (!Objects.equals(before.cover(), after.cover()) && (hasColor || image == null)) {
      out.add(entry(hasColor ? "cover_set" : "cover_removed", "color", after.cover()));
    }
  }

  private static void labelEntries(CardSnapshot before, CardSnapshot after, List<Entry> out) {
    Set<Integer> beforeIds = new HashSet<>();
    before.labels().forEach(l -> beforeIds.add(l.id()));
    Set<Integer> afterIds = new HashSet<>();
    after.labels().forEach(l -> afterIds.add(l.id()));
    for (LabelSnapshot label : after.labels()) {
      if (!beforeIds.contains(label.id())) {
        out.add(entry("label_added", "name", label.name(), "color", label.color()));
      }
    }
    for (LabelSnapshot label : before.labels()) {
      if (!afterIds.contains(label.id())) {
        out.add(entry("label_removed", "name", label.name(), "color", label.color()));
      }
    }
  }

  private static @Nullable Long seconds(@Nullable Instant instant) {
    return instant == null ? null : instant.getEpochSecond();
  }

  private static @Nullable Integer imageId(CardSnapshot snapshot) {
    CoverImage image = snapshot.coverImage();
    return image == null ? null : image.id();
  }

  /** Vrai pour une couleur que PHP juge vraie (ni {@code null}, ni {@code ""}, ni {@code "0"}). */
  private static boolean isTruthy(@Nullable String color) {
    return color != null && !color.isEmpty() && !"0".equals(color);
  }

  private static Entry entry(String type) {
    return new Entry(type, new LinkedHashMap<>());
  }

  private static Entry entry(String type, String key, @Nullable Object value) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put(key, value);
    return new Entry(type, data);
  }

  private static Entry entry(
      String type, String key1, @Nullable Object value1, String key2, @Nullable Object value2) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put(key1, value1);
    data.put(key2, value2);
    return new Entry(type, data);
  }
}

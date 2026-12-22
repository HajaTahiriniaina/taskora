package com.taskora.imports.domain.trello;

import static java.util.Map.entry;

import java.util.Map;

/** {@code COLORS} et {@code BACKGROUNDS} de {@code TrelloImporter} (IF10). */
public final class TrelloColors {
  private static final Map<String, String> COLORS =
      Map.ofEntries(
          entry("green", "#4bce97"),
          entry("yellow", "#e2b203"),
          entry("orange", "#fea362"),
          entry("red", "#f87168"),
          entry("purple", "#9f8fef"),
          entry("blue", "#579dff"),
          entry("sky", "#6cc3e0"),
          entry("lime", "#94c748"),
          entry("pink", "#e774bb"),
          entry("black", "#8590a2"),
          entry("green_dark", "#1f845a"),
          entry("yellow_dark", "#946f00"),
          entry("orange_dark", "#c25100"),
          entry("red_dark", "#c9372c"),
          entry("purple_dark", "#6e5dc6"),
          entry("blue_dark", "#0c66e4"),
          entry("sky_dark", "#227d9b"),
          entry("lime_dark", "#5b7f24"),
          entry("pink_dark", "#ae4787"),
          entry("black_dark", "#626f86"),
          entry("green_light", "#7ee2b8"),
          entry("yellow_light", "#f5cd47"),
          entry("orange_light", "#fec195"),
          entry("red_light", "#fd9891"),
          entry("purple_light", "#b8acf6"),
          entry("blue_light", "#85b8ff"),
          entry("sky_light", "#9dd9ee"),
          entry("lime_light", "#b3df72"),
          entry("pink_light", "#f797d2"),
          entry("black_light", "#b3b9c4"));

  private static final Map<String, String> BACKGROUNDS =
      Map.ofEntries(
          entry("blue", "ocean"),
          entry("orange", "sunset"),
          entry("green", "forest"),
          entry("red", "berry"),
          entry("purple", "aurora"),
          entry("pink", "peach"),
          entry("lime", "lagoon"),
          entry("sky", "lagoon"),
          entry("grey", "graphite"));

  private TrelloColors() {}

  /**
   * Table des 30 couleurs Trello vers hexadécimal.
   *
   * @return table
   */
  public static Map<String, String> colors() {
    return COLORS;
  }

  /**
   * Table {@code prefs.background} vers fond Taskora.
   *
   * @return table
   */
  public static Map<String, String> backgrounds() {
    return BACKGROUNDS;
  }
}

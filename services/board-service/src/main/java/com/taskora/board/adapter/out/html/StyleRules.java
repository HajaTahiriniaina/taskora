package com.taskora.board.adapter.out.html;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Premier filtre des attributs {@code style} (avant le filtre définitif du domaine, {@code
 * RichText}, qui ne garde que {@code color}, {@code background-color} et {@code text-align}) : les
 * déclarations qui portent un vecteur d'injection ({@code url(}, {@code expression(}, {@code
 * javascript:}, {@code @import}, {@code behavior}, {@code -moz-binding}, chevrons, antislash) sont
 * retirées avant même la politique OWASP, qui les refuserait de la même façon.
 */
final class StyleRules {
  private static final Pattern DANGEROUS =
      Pattern.compile(
          "url\\s*\\(|expression\\s*\\(|javascript:|vbscript:|@import|behaviou?r|-moz-binding"
              + "|[<>\\\\]");

  private StyleRules() {}

  /**
   * Vrai si la valeur porte un vecteur d'injection.
   *
   * @param value valeur ou déclaration
   * @return vrai si elle doit être refusée
   */
  static boolean isDangerous(String value) {
    return DANGEROUS.matcher(value.toLowerCase(Locale.ROOT)).find();
  }

  /**
   * Retire les déclarations dangereuses d'un attribut {@code style}.
   *
   * @param style valeur décodée de l'attribut
   * @return valeur sans déclaration dangereuse, ou {@code null} si l'attribut doit disparaître
   *     (toutes ses déclarations étaient dangereuses)
   */
  static @Nullable String withoutDangerousDeclarations(String style) {
    if (style.isEmpty() || !isDangerous(style)) {
      return style;
    }
    List<String> kept = new ArrayList<>();
    for (String declaration : style.split(";", -1)) {
      if (!isDangerous(declaration)) {
        kept.add(declaration);
      }
    }
    String joined = String.join(";", kept);
    return joined.isBlank() ? null : joined;
  }
}

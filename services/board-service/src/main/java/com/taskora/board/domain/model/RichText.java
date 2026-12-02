package com.taskora.board.domain.model;

import java.util.function.UnaryOperator;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Texte riche des descriptions et commentaires (B-ADR-7, {@code RichText.php} de Symfony). Le
 * domaine n'importe jamais OWASP : le nettoyeur HTML est injecté.
 *
 * <p>Squelette (BackTesteur) : corps à écrire par BackCodeur.
 */
public final class RichText {
  private RichText() {}

  /**
   * {@code RichText::isHtml} : la valeur (déjà rognée) commence, après des espaces, par {@code <p},
   * {@code <h1} à {@code <h6}, {@code <ul}, {@code <ol}, {@code <blockquote}, {@code <pre}, {@code
   * <div}, {@code <hr}, {@code <img}, {@code <span}, {@code <strong}, {@code <em}, {@code <a} ou
   * {@code <br} suivi d'un blanc, de {@code >} ou de {@code /} (insensible à la casse).
   *
   * @param value texte
   * @return vrai si c'est du HTML de l'éditeur
   */
  public static boolean isHtml(String value) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code RichText::clean} : {@code trim} de PHP ; vide → {@code null} ; texte qui n'est pas du
   * HTML → inchangé (Markdown hérité) ; sinon nettoyage par {@code sanitizer}, filtre des styles
   * ({@code color}, {@code background-color}, {@code text-align} seulement), puis {@code null} si
   * le HTML ne contient ni texte, ni {@code img}, {@code hr}, {@code input} ({@code strip_tags}).
   *
   * @param value texte reçu, ou {@code null}
   * @param sanitizer nettoyeur HTML (équivalent de {@code HtmlSanitizer::sanitize})
   * @return texte à stocker, ou {@code null}
   */
  public static @Nullable String clean(@Nullable String value, UnaryOperator<String> sanitizer) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

package com.taskora.board.adapter.out.html;

import java.util.function.UnaryOperator;

/**
 * Nettoyeur HTML de politique {@code app.rich_text} (B-ADR-7 : OWASP Java HTML Sanitizer, seul
 * paquet qui importe {@code org.owasp.html}). {@link #apply} = {@code HtmlSanitizer::sanitize} de
 * Symfony : troncature à 200 000 octets, élément non autorisé supprimé avec son contenu, {@code
 * rel} et {@code target} forcés sur {@code <a>}. Le traitement complet ({@code trim}, styles,
 * {@code null}) est celui de {@code com.taskora.board.domain.model.RichText}.
 *
 * <p>Squelette (BackTesteur), sans dépendance OWASP : BackCodeur l'ajoute et écrit le corps.
 */
public final class OwaspRichTextSanitizer implements UnaryOperator<String> {

  /** Crée le nettoyeur (la politique est construite une fois, immuable, sûre entre threads). */
  public OwaspRichTextSanitizer() {
    // la politique est construite par BackCodeur
  }

  @Override
  public String apply(String html) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

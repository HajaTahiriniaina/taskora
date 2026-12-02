package com.taskora.board.application.port.out;

import java.util.function.UnaryOperator;

/**
 * Nettoyage du HTML riche selon la politique {@code app.rich_text} de Symfony (B-ADR-7 point 2) :
 * troncature à 200 000 octets avant l'analyse, éléments non autorisés supprimés avec leur contenu,
 * attributs et URL filtrés, {@code rel} et {@code target} forcés sur les liens. Le traitement
 * complet ({@code trim}, styles, {@code null} pour un éditeur vide) est celui de {@link
 * com.taskora.board.domain.model.RichText#clean}, qui reçoit ce port comme {@link UnaryOperator}.
 */
public interface RichTextSanitizerPort extends UnaryOperator<String> {

  /**
   * Nettoie un HTML déjà rogné.
   *
   * @param html HTML reçu
   * @return HTML nettoyé (styles non encore filtrés)
   */
  String sanitize(String html);

  @Override
  default String apply(String html) {
    return sanitize(html);
  }
}

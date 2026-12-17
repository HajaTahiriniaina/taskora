package com.taskora.imports.domain.trello;

/** {@code TrelloImporter::norm} (I-ADR-1). */
public final class TrelloNameNormalizer {
  private TrelloNameNormalizer() {}

  /**
   * Nom normalisé comme PHP : {@code mb_strtolower(trim)}, translittération {@code iconv
   * ASCII//TRANSLIT//IGNORE} de libiconv, espaces réduits.
   *
   * @param name nom
   * @return clé de rapprochement
   */
  public static String normalize(String name) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}

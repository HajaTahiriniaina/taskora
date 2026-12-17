package com.taskora.imports.domain.trello;

import java.util.function.Function;

/** Réécriture des liens internes {@code trello.com/c/<8 car.>} (IF14), reprise par board-service. */
public final class CardLinkRewriter {
  private CardLinkRewriter() {}

  /**
   * Résultat de la réécriture.
   *
   * @param text texte réécrit
   * @param count nombre de liens réécrits
   */
  public record Result(String text, int count) {}

  /**
   * Réécrit les liens vers les cartes du tableau en {@code /boards/{id}?card={cardId}}.
   *
   * @param text texte ou nul
   * @param boardId identifiant du tableau
   * @param cardIdByShortLink identifiant de la carte, ou nul si le lien n'est pas d'une carte
   *     importée
   * @return texte réécrit et nombre de remplacements
   */
  public static Result rewrite(
      String text, long boardId, Function<String, Long> cardIdByShortLink) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}

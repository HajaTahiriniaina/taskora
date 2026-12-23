package com.taskora.board.domain.model;

import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Réécriture des liens internes {@code trello.com/c/<8 car.>} (IF14), copie attendue de {@code
 * com.taskora.imports.domain.trello.CardLinkRewriter} d'import-service (I-ADR-10, ordre de travail
 * T1 §5.1 point 4). Squelette posé par BackTesteur : comportement à écrire par le lot CB.
 */
public final class CardLinkRewriter {

  private CardLinkRewriter() {}

  /**
   * Résultat de la réécriture.
   *
   * @param text texte réécrit
   * @param count nombre de liens réécrits
   */
  public record Result(@Nullable String text, int count) {}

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
      @Nullable String text, long boardId, Function<String, @Nullable Long> cardIdByShortLink) {
    throw new UnsupportedOperationException("lot CB : CardLinkRewriter.rewrite");
  }
}

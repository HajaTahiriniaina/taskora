package com.taskora.board.domain.model;

import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Réécriture des liens internes {@code trello.com/c/<8 car.>} (IF14). Copie de {@code
 * com.taskora.imports.domain.trello.CardLinkRewriter} d'import-service (I-ADR-10, ordre de travail
 * T1 §5.1 point 4) : toute évolution de l'un se reporte sur l'autre.
 */
public final class CardLinkRewriter {
  private static final Pattern LINK =
      Pattern.compile(
          "https?://trello\\.com/c/([A-Za-z0-9]{8})(?:/[^ \\t\\n\\x0B\\f\\r)\\]\"'<>]*)?");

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
    if (text == null) {
      return new Result(null, 0);
    }
    Matcher matcher = LINK.matcher(text);
    StringBuilder out = new StringBuilder();
    int count = 0;
    while (matcher.find()) {
      Long cardId = cardIdByShortLink.apply(String.valueOf(matcher.group(1)));
      String replacement = String.valueOf(matcher.group());
      if (cardId != null) {
        replacement = "/boards/" + boardId + "?card=" + cardId;
        count++;
      }
      matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
    }
    matcher.appendTail(out);
    return new Result(out.toString(), count);
  }
}

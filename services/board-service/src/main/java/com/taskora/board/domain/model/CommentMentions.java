package com.taskora.board.domain.model;

import java.util.List;

/**
 * Mentions d'un commentaire (B-ADR-16 point 2) : puces ({@code data-type="mention"} et {@code
 * data-id} dans une même balise du contenu stocké, expression de {@code CardController::comment})
 * et texte {@code @Nom} ({@code mb_stripos} sur le texte brut). Seuls les membres du tableau
 * comptent.
 */
public final class CommentMentions {
  private CommentMentions() {}

  /**
   * Membre du tableau.
   *
   * @param id utilisateur
   * @param name nom ({@code user.name}, peut être vide)
   */
  public record Member(UserId id, String name) {}

  /**
   * Identifiants des puces, dans l'ordre de PHP (captures du premier groupe, puis du second),
   * doublons compris, {@code "0"} retiré ({@code array_filter}), {@code intval} (saturé à {@code
   * Long.MAX_VALUE}).
   *
   * @param storedContent contenu stocké
   * @return identifiants
   */
  public static List<Long> chipIds(String storedContent) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Membres dont {@code '@' + nom} apparaît dans le texte brut, sans casse ({@link PhpCaseFold}),
   * dans l'ordre de la liste reçue.
   *
   * @param plainText texte brut
   * @param members membres du tableau
   * @return membres trouvés
   */
  public static List<UserId> textMatched(String plainText, List<Member> members) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Membres mentionnés par puce ou par texte, sans doublon, par id croissant.
   *
   * @param storedContent contenu stocké
   * @param plainText texte brut
   * @param members membres du tableau
   * @return membres mentionnés
   */
  public static List<UserId> mentioned(
      String storedContent, String plainText, List<Member> members) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

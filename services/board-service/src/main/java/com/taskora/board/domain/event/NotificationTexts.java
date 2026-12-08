package com.taskora.board.domain.event;

import com.taskora.board.domain.model.PhpDisplayWidth;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Textes exacts des notifications de T1 (boards-members.md, {@code BoardController} Symfony) et de
 * T2 (cards.md, {@code CardController} Symfony).
 */
public final class NotificationTexts {
  private static final DateTimeFormatter DUE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu");

  /** Largeur du texte brut dans le message {@code card_comment} ({@code mb_strimwidth}). */
  private static final int COMMENT_WIDTH = 80;

  private NotificationTexts() {}

  /**
   * {@code <acteur> vous a ajouté au tableau « <titre> »} ; acteur absent → {@code Quelqu'un}.
   *
   * @param actorName nom de l'acteur, ou {@code null}
   * @param boardTitle titre du tableau
   * @return message
   */
  public static String boardInvite(@Nullable String actorName, String boardTitle) {
    return (actorName == null ? "Quelqu'un" : actorName)
        + " vous a ajouté au tableau « "
        + boardTitle
        + " »";
  }

  /**
   * {@code <nouveau membre> a rejoint le tableau « <titre> »}.
   *
   * @param memberName nom du nouveau membre
   * @param boardTitle titre du tableau
   * @return message
   */
  public static String memberJoined(String memberName, String boardTitle) {
    return memberName + " a rejoint le tableau « " + boardTitle + " »";
  }

  /**
   * {@code <acteur> vous a assigné la carte « <titre> »} (cards.md, {@code
   * CardController::assign}).
   *
   * @param actorName nom de l'acteur
   * @param cardTitle titre de la carte
   * @return message
   */
  public static String cardAssigned(String actorName, String cardTitle) {
    return actorName + " vous a assigné la carte « " + cardTitle + " »";
  }

  /**
   * {@code <acteur> a déplacé « <carte> » vers « <liste> »} (déplacement vers une autre liste).
   *
   * @param actorName nom de l'acteur
   * @param cardTitle titre de la carte
   * @param targetListTitle titre de la liste d'arrivée
   * @return message
   */
  public static String cardMoved(String actorName, String cardTitle, String targetListTitle) {
    return actorName + " a déplacé « " + cardTitle + " » vers « " + targetListTitle + " »";
  }

  /**
   * {@code <acteur> a fixé l'échéance de « <carte> » au JJ/MM/AAAA}. La date est celle de
   * l'échéance en UTC (E31) : {@code card.due_date} est une heure murale UTC.
   *
   * @param actorName nom de l'acteur
   * @param cardTitle titre de la carte
   * @param dueDate échéance fixée
   * @return message
   */
  public static String cardDue(String actorName, String cardTitle, Instant dueDate) {
    return actorName
        + " a fixé l'échéance de « "
        + cardTitle
        + " » au "
        + DUE_FORMAT.format(dueDate.atOffset(ZoneOffset.UTC));
  }

  /**
   * {@code <acteur> vous a retiré du tableau « <titre> »}.
   *
   * @param actorName nom de l'acteur
   * @param boardTitle titre du tableau
   * @return message
   */
  public static String memberRemoved(String actorName, String boardTitle) {
    return actorName + " vous a retiré du tableau « " + boardTitle + " »";
  }

  /**
   * {@code card_comment} : {@code <auteur> a commenté « <titre> » : <mb_strimwidth(texte brut, 0,
   * 80, '…')>} (largeur de {@link com.taskora.board.domain.model.PhpDisplayWidth}).
   *
   * @param authorName nom de l'auteur
   * @param cardTitle titre de la carte
   * @param plainText texte brut complet du commentaire (tronqué ici à la largeur 80)
   * @return message exact
   */
  public static String cardComment(String authorName, String cardTitle, String plainText) {
    return authorName
        + " a commenté « "
        + cardTitle
        + " » : "
        + PhpDisplayWidth.trim(plainText, COMMENT_WIDTH);
  }
}

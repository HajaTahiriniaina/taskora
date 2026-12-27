package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.TrelloImportCommand;
import com.taskora.board.domain.model.TrelloImportCommand.Activity;
import com.taskora.board.domain.model.TrelloImportCommand.Card;
import com.taskora.board.domain.model.TrelloImportCommand.Comment;
import com.taskora.board.domain.model.TrelloImportCommand.File;
import com.taskora.board.domain.model.TrelloImportCommand.Label;
import com.taskora.board.domain.model.TrelloImportCommand.ListItem;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Lectures et écritures de l'import, toutes dans la transaction de l'appelant. Les listes
 * d'identifiants rendues suivent l'ordre de la commande.
 */
public interface TrelloImportWritePort {

  /**
   * Description d'une carte verrouillée.
   *
   * @param boardId tableau de la carte
   * @param bytes taille de la description en octets (0 si absente)
   * @param description {@code null} si absente ou plus grande que la borne demandée
   */
  record CardText(int boardId, long bytes, @Nullable String description) {}

  /**
   * Verrouille la carte et lit sa description, sauf au-delà de {@code maxBytes} ; vide : disparue.
   */
  Optional<CardText> lockCardText(int cardId, int maxBytes);

  /**
   * Reçu déjà enregistré.
   *
   * @param commandSha256 empreinte de la commande appliquée
   * @param boardId tableau créé
   * @param cardLinks liens réécrits
   */
  record Receipt(String commandSha256, int boardId, int cardLinks) {}

  /**
   * Inscrit le reçu ; attend la validation d'un envoi simultané de la même clé.
   *
   * @return reçu existant, ou vide si la clé vient d'être prise
   */
  Optional<Receipt> reserveReceipt(String idempotencyKey, String commandSha256, Instant now);

  /** Enregistre le résultat dans le reçu. */
  void completeReceipt(String idempotencyKey, BoardId board, int cardLinks);

  /** Le compte existe. */
  boolean userExists(UserId user);

  /** Comptes partageant au moins un tableau avec celui-ci, corbeille comprise (EI9). */
  Set<Integer> neighbours(UserId user);

  /** Crée le tableau avec son {@code card_seq} final. */
  BoardId insertBoard(
      TrelloImportCommand.Board board, UserId owner, int cardSeq, Instant createdAt);

  /** Adhésions du propriétaire puis des membres. */
  void insertMembers(BoardId board, UserId owner, List<Integer> memberIds, Instant joinedAt);

  /** Étiquettes ; rend leurs identifiants. */
  List<Integer> insertLabels(BoardId board, List<Label> labels);

  /** Listes ; rend leurs identifiants. */
  List<Integer> insertLists(BoardId board, List<ListItem> lists);

  /** Cartes ; rend leurs identifiants. */
  List<Integer> insertCards(BoardId board, List<Card> cards, List<Integer> listIds);

  /** Étiquettes des cartes. */
  void insertCardLabels(List<Card> cards, List<Integer> cardIds, List<Integer> labelIds);

  /** Assignés des cartes. */
  void insertAssignees(List<Card> cards, List<Integer> cardIds);

  /** Éléments de checklist, position = rang. */
  void insertChecklistItems(List<Card> cards, List<Integer> cardIds);

  /** Commentaires. */
  void insertComments(List<Comment> comments, List<Integer> cardIds);

  /** Historique. */
  void insertActivities(List<Activity> activities, List<Integer> cardIds);

  /** File des fichiers à copier, en {@code pending}. */
  void insertFiles(BoardId board, List<File> files, List<Integer> cardIds);

  /** Remplace les descriptions, par identifiant de carte. */
  void updateDescriptions(Map<Integer, String> descriptionByCardId);
}

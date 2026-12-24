package com.taskora.board.domain.model;

import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Commande {@code TrelloImportCommand/v1} produite par l'analyseur d'import-service
 * (board-service.internal.yaml). Les références internes sont des index dans les listes ; les dates
 * sont des heures murales, écrites sans conversion.
 *
 * @param version version du contrat
 * @param ownerId importateur, propriétaire du tableau
 * @param board tableau
 * @param memberIds membres hors propriétaire
 * @param labels étiquettes
 * @param lists listes
 * @param cards cartes
 * @param comments commentaires
 * @param activities historique
 * @param files fichiers à copier
 * @param cardSeq plus grand numéro attribué
 */
public record TrelloImportCommand(
    int version,
    int ownerId,
    Board board,
    List<Integer> memberIds,
    List<Label> labels,
    List<ListItem> lists,
    List<Card> cards,
    List<Comment> comments,
    List<Activity> activities,
    List<File> files,
    int cardSeq) {

  /** Tableau. */
  public record Board(String title, @Nullable String description, String background) {}

  /** Étiquette. */
  public record Label(String name, String color) {}

  /** Liste. */
  public record ListItem(String title, int position, @Nullable String archivedAt) {}

  /** Carte ({@code list} et {@code labels} : index). */
  public record Card(
      int list,
      String title,
      int position,
      int number,
      String createdAt,
      @Nullable String archivedAt,
      @Nullable String description,
      @Nullable String dueDate,
      boolean completed,
      @Nullable String cover,
      List<Integer> labels,
      List<Integer> assigneeIds,
      List<ChecklistItem> checklist,
      @Nullable String shortLink) {}

  /** Élément de checklist. */
  public record ChecklistItem(String title, boolean done) {}

  /** Commentaire. */
  public record Comment(
      int card, int authorId, @Nullable String externalAuthor, String content, String createdAt) {}

  /** Entrée d'historique. */
  public record Activity(
      int card,
      @Nullable Integer userId,
      String type,
      Map<String, @Nullable Object> data,
      String createdAt,
      @Nullable String externalActor) {}

  /** Fichier en attente de copie. */
  public record File(
      int card,
      String trelloId,
      String url,
      String name,
      int bytes,
      String date,
      @Nullable Integer uploaderId,
      boolean cover) {}
}

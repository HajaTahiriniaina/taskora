package com.taskora.imports.domain.model;

import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code TrelloImportCommand/v1} (board-service.internal.yaml, I-ADR-3) : valeurs prêtes à écrire,
 * références internes par index. Dates en heure murale {@code yyyy-MM-dd HH:mm:ss}.
 */
public record TrelloImportCommand(
    int version,
    long ownerId,
    Board board,
    List<Long> memberIds,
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

  /** Liste ({@code archivedAt} : heure murale ou nul). */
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
      List<Long> assigneeIds,
      List<ChecklistItem> checklist,
      @Nullable String shortLink) {}

  /** Élément de checklist. */
  public record ChecklistItem(String title, boolean done) {}

  /** Commentaire ({@code authorId} : importateur si l'auteur n'est pas rapproché). */
  public record Comment(
      int card, long authorId, @Nullable String externalAuthor, String content, String createdAt) {}

  /** Entrée d'historique. */
  public record Activity(
      int card,
      @Nullable Long userId,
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
      long bytes,
      String date,
      @Nullable Long uploaderId,
      boolean cover) {}
}

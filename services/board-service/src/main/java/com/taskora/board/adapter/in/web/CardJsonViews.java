package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ActorView;
import com.taskora.board.application.port.in.AttachmentView;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.in.ChecklistItemView;
import com.taskora.board.application.port.in.CommentCreatedView;
import com.taskora.board.application.port.in.CommentView;
import com.taskora.board.application.port.in.UserView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corps JSON des cartes, champ pour champ comme {@code Presenter::card} et {@code
 * Presenter::cardDetail} de Symfony (schémas {@code CardFields}, {@code CardDetail}), dans l'ordre
 * de Symfony. Dates ATOM : heure de Paris, {@code dueDate} en {@code +00:00} (E31), secondes
 * entières. Public pour les contrôleurs des autres lots de T2 (listes de cartes, archives, PATCH).
 */
public final class CardJsonViews {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private CardJsonViews() {}

  /**
   * Utilisateur ({@code Presenter::user}).
   *
   * @param user utilisateur, ou {@code null}
   * @return objet JSON, ou {@code null}
   */
  public static @Nullable Map<String, @Nullable Object> user(@Nullable UserView user) {
    if (user == null) {
      return null;
    }
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", user.id());
    out.put("name", user.name());
    out.put("email", user.email());
    out.put("avatarColor", user.avatarColor());
    return out;
  }

  /**
   * Auteur d'un commentaire ou acteur d'historique : la clé {@code external} n'existe que pour un
   * auteur externe.
   *
   * @param actor acteur, ou {@code null}
   * @return objet JSON, ou {@code null}
   */
  public static @Nullable Map<String, @Nullable Object> actor(@Nullable ActorView actor) {
    if (actor == null) {
      return null;
    }
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", actor.id());
    out.put("name", actor.name());
    out.put("email", actor.email());
    out.put("avatarColor", actor.avatarColor());
    if (actor.external()) {
      out.put("external", true);
    }
    return out;
  }

  /**
   * Carte ({@code CardFields}).
   *
   * @param card carte
   * @return objet JSON
   */
  public static Map<String, @Nullable Object> card(CardView card) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", card.id());
    out.put("listId", card.listId());
    out.put("number", card.number());
    out.put("title", card.title());
    out.put("description", card.description());
    out.put("position", card.position());
    out.put("dueDate", JsonViews.date(card.dueDate()));
    out.put("completed", card.completed());
    out.put("archivedAt", JsonViews.date(card.archivedAt()));
    out.put("cover", card.cover());
    out.put("coverImage", card.coverImage());
    out.put("coverAttachmentId", card.coverAttachmentId());
    out.put("priority", card.priority());
    out.put("labelIds", card.labelIds());
    out.put("assignees", card.assignees().stream().map(CardJsonViews::user).toList());
    out.put("commentCount", card.commentCount());
    out.put("attachmentCount", card.attachmentCount());
    out.put("checklistTotal", card.checklistTotal());
    out.put("checklistDone", card.checklistDone());
    out.put("customValues", customValues(card.customValues()));
    out.put("createdAt", JsonViews.date(card.createdAt()));
    return out;
  }

  /**
   * Liste de cartes.
   *
   * @param cards cartes
   * @return tableau JSON
   */
  public static List<Map<String, @Nullable Object>> cards(List<CardView> cards) {
    return cards.stream().map(CardJsonViews::card).toList();
  }

  /**
   * Fiche d'une carte ({@code CardDetail}).
   *
   * @param detail fiche
   * @return objet JSON
   */
  public static Map<String, @Nullable Object> detail(CardDetailView detail) {
    Map<String, @Nullable Object> out = card(detail.card());
    out.put("listTitle", detail.listTitle());
    out.put("listArchived", detail.listArchived());
    out.put("createdBy", user(detail.createdBy()));
    out.put("comments", detail.comments().stream().map(CardJsonViews::comment).toList());
    out.put("checklist", detail.checklist().stream().map(CardJsonViews::checklistItem).toList());
    out.put("attachments", detail.attachments().stream().map(CardJsonViews::attachment).toList());
    return out;
  }

  /**
   * Réponse 201 de {@code addComment} ({@code CommentCreated}) : commentaire et pièces jointes
   * créées, dans l'ordre de création.
   *
   * @param created commentaire créé
   * @return objet JSON
   */
  public static Map<String, @Nullable Object> commentCreated(CommentCreatedView created) {
    Map<String, @Nullable Object> out = comment(created.comment());
    out.put("attachments", created.attachments().stream().map(CardJsonViews::attachment).toList());
    return out;
  }

  private static Map<String, @Nullable Object> comment(CommentView comment) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", comment.id());
    out.put("content", comment.content());
    out.put("author", actor(comment.author()));
    out.put("createdAt", JsonViews.date(comment.createdAt()));
    return out;
  }

  static Map<String, @Nullable Object> checklistItem(ChecklistItemView item) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", item.id());
    out.put("content", item.content());
    out.put("done", item.done());
    out.put("position", item.position());
    return out;
  }

  private static Map<String, @Nullable Object> attachment(AttachmentView a) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", a.id());
    out.put("name", a.name());
    out.put("url", a.url());
    out.put("mime", a.mime());
    out.put("size", a.size());
    out.put("image", a.image());
    out.put("thumbUrl", a.thumbUrl());
    out.put("ext", a.ext());
    out.put("commentId", a.commentId());
    out.put("uploader", user(a.uploader()));
    out.put("createdAt", JsonViews.date(a.createdAt()));
    return out;
  }

  /** {@code (object) $values} : objet JSON (même vide), valeurs stockées relues telles quelles. */
  private static Map<String, @Nullable Object> customValues(Map<Integer, @Nullable String> values) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    for (Map.Entry<Integer, @Nullable String> entry : values.entrySet()) {
      String stored = entry.getValue();
      out.put(Integer.toString(entry.getKey()), stored == null ? null : JSON.readTree(stored));
    }
    return out;
  }
}

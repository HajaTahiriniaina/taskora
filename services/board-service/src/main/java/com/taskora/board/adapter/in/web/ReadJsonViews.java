package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ArchivedCardPageView;
import com.taskora.board.application.port.in.ArchivedCardView;
import com.taskora.board.application.port.in.BoardTrashView;
import com.taskora.board.application.port.in.CardPageView;
import com.taskora.board.application.port.in.DeletionView;
import com.taskora.board.application.port.in.ListView;
import com.taskora.board.application.port.in.TrashedCardView;
import com.taskora.board.application.port.in.TrashedListView;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Corps JSON des lectures de pages, d'archives et de corbeille (lot C de T2), champ pour champ
 * comme {@code Presenter} et {@code TrashController} de Symfony, dans l'ordre de Symfony.
 */
final class ReadJsonViews {
  private ReadJsonViews() {}

  /** Page de cartes ({@code CardPage}). */
  static Map<String, @Nullable Object> page(CardPageView page) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("items", CardJsonViews.cards(page.items()));
    out.put("total", page.total());
    out.put("offset", page.offset());
    out.put("hasMore", page.hasMore());
    return out;
  }

  /** Pages groupées : objet dont les clés sont les identifiants de liste (chaînes). */
  static Map<String, @Nullable Object> pages(Map<Integer, CardPageView> pages) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    pages.forEach((list, page) -> out.put(Integer.toString(list), page(page)));
    return out;
  }

  /** Archives ({@code ArchivedCardPage}) : carte + {@code listTitle}. */
  static Map<String, @Nullable Object> archived(ArchivedCardPageView page) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("items", page.items().stream().map(ReadJsonViews::archivedCard).toList());
    out.put("total", page.total());
    out.put("hasMore", page.hasMore());
    return out;
  }

  private static Map<String, @Nullable Object> archivedCard(ArchivedCardView view) {
    Map<String, @Nullable Object> out = CardJsonViews.card(view.card());
    out.put("listTitle", view.listTitle());
    return out;
  }

  /** Liste ({@code List}). */
  static Map<String, @Nullable Object> list(ListView list) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", list.id());
    out.put("title", list.title());
    out.put("position", list.position());
    out.put("color", list.color());
    out.put("archivedAt", JsonViews.date(list.archivedAt()));
    out.put("cardCount", list.cardCount());
    return out;
  }

  /** Corbeille d'un tableau ({@code BoardTrash}). */
  static Map<String, @Nullable Object> trash(BoardTrashView trash) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("retentionDays", BoardTrashView.RETENTION_DAYS);
    out.put("lists", trash.lists().stream().map(ReadJsonViews::trashedList).toList());
    out.put("cards", trash.cards().stream().map(ReadJsonViews::trashedCard).toList());
    return out;
  }

  private static Map<String, @Nullable Object> trashedList(TrashedListView view) {
    Map<String, @Nullable Object> out = list(view.list());
    deletion(out, view.deletion());
    return out;
  }

  private static Map<String, @Nullable Object> trashedCard(TrashedCardView card) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", card.id());
    out.put("number", card.number());
    out.put("title", card.title());
    out.put("listId", card.listId());
    out.put("listTitle", card.listTitle());
    out.put("listDeleted", card.listDeleted());
    out.put("archived", card.archived());
    deletion(out, card.deletion());
    return out;
  }

  private static void deletion(Map<String, @Nullable Object> out, DeletionView deletion) {
    out.put("deletedAt", JsonViews.date(deletion.deletedAt()));
    out.put("deletedBy", deletion.deletedBy());
    out.put("purgeAt", JsonViews.date(deletion.purgeAt()));
  }
}

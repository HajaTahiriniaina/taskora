package com.taskora.imports.domain.trello;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/** {@code TrelloImporter::historyEntries} (IF13). */
public final class TrelloHistoryMapper {
  private static final String NAME = "name";
  private static final String CARD = "card";
  private static final String DEFAULT_COLOR = "#94a3b8";

  private TrelloHistoryMapper() {}

  /**
   * Entrée d'historique : type d'activité et charge.
   *
   * @param type type
   * @param data charge (valeurs brutes de l'export, comme PHP)
   */
  public record Entry(String type, Map<String, @Nullable Object> data) {}

  /**
   * Zéro entrée ou plus pour une action Trello.
   *
   * @param action action (Map/List/String/Number/Boolean/null, I-ADR-1 point 5)
   * @param memberNames noms des membres par identifiant
   * @return entrées dans l'ordre de PHP
   */
  public static List<Entry> historyEntries(
      Map<String, @Nullable Object> action, Map<String, String> memberNames) {
    Map<?, ?> data = map(action.get("data"));
    List<Entry> out = new ArrayList<>();
    String type = action.get("type") instanceof String text ? text : "";
    switch (type) {
      case "createCard" -> out.add(entry("created", "list", or(map(data.get("list")), NAME, "")));
      case "updateCard" -> update(data, out);
      case "addMemberToCard", "removeMemberFromCard" -> {
        Object name = map(action.get("member")).get("fullName");
        if (name == null) {
          String known = memberNames.get(PhpString.of(data.get("idMember")));
          name = known == null ? "un membre" : known;
        }
        String kind = "addMemberToCard".equals(type) ? "member_added" : "member_removed";
        out.add(entry(kind, NAME, name));
      }
      case "addAttachmentToCard" ->
          out.add(entry("attachment", NAME, or(map(data.get("attachment")), NAME, "pièce jointe")));
      case "addLabelToCard", "removeLabelFromCard" -> out.add(label(type, data));
      case "updateCheckItemStateOnCard" -> {
        Map<?, ?> item = map(data.get("checkItem"));
        String kind = "complete".equals(item.get("state")) ? "checklist_done" : "checklist_undone";
        out.add(entry(kind, "item", or(item, NAME, "")));
      }
      default -> {
        // Les autres actions de Trello n'ont pas d'équivalent.
      }
    }
    return out;
  }

  private static void update(Map<?, ?> data, List<Entry> out) {
    Map<?, ?> old = map(data.get("old"));
    Map<?, ?> card = map(data.get(CARD));
    if (data.get("listBefore") != null && data.get("listAfter") != null) {
      Map<String, @Nullable Object> moved = new LinkedHashMap<>();
      moved.put("from", or(map(data.get("listBefore")), NAME, ""));
      moved.put("to", or(map(data.get("listAfter")), NAME, ""));
      out.add(new Entry("moved", moved));
    }
    if (old.containsKey("dueComplete")) {
      String kind = PhpString.empty(card.get("dueComplete")) ? "reopened" : "completed";
      out.add(new Entry(kind, new LinkedHashMap<>()));
    }
    if (old.containsKey("due")) {
      out.add(
          PhpString.empty(card.get("due"))
              ? new Entry("due_removed", new LinkedHashMap<>())
              : entry("due_set", "due", card.get("due")));
    }
    if (old.containsKey(NAME)) {
      Map<String, @Nullable Object> renamed = new LinkedHashMap<>();
      renamed.put("from", old.get(NAME));
      renamed.put("to", or(card, NAME, ""));
      out.add(new Entry("renamed", renamed));
    }
    if (old.containsKey("desc")) {
      out.add(new Entry("description", new LinkedHashMap<>()));
    }
  }

  private static Entry label(String type, Map<?, ?> data) {
    Map<?, ?> label = map(data.get("label"));
    Object name = label.get(NAME);
    if (name == null) {
      name = or(data, "text", "");
    }
    Object color = label.get("color");
    Map<String, @Nullable Object> payload = new LinkedHashMap<>();
    payload.put(NAME, name);
    payload.put(
        "color",
        color instanceof String key
            ? TrelloColors.colors().getOrDefault(key, DEFAULT_COLOR)
            : DEFAULT_COLOR);
    return new Entry("addLabelToCard".equals(type) ? "label_added" : "label_removed", payload);
  }

  private static Entry entry(String type, String key, @Nullable Object value) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put(key, value);
    return new Entry(type, data);
  }

  private static Map<?, ?> map(@Nullable Object value) {
    return value instanceof Map<?, ?> map ? map : Map.of();
  }

  private static Object or(Map<?, ?> map, String key, Object fallback) {
    Object value = map.get(key);
    return value == null ? fallback : value;
  }
}

package com.taskora.imports.support;

import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;

import java.util.List;
import java.util.Map;

/** Exports aux bornes d'ID5 : compteur de commentaires et imbrication de la donnée d'activité. */
public final class Id5Exports {
  /**
   * Tableaux imbriqués admis sous une clé de la donnée d'activité : {@code json_valid} de MariaDB
   * 11.8 accepte 31 niveaux, objet englobant compris, et refuse le 32e.
   */
  public static final int MAX_NESTING = 30;

  private Id5Exports() {}

  public static Map<String, Object> withCommentCounter(long comments) {
    Map<String, Object> export = Exports.oneCard();
    @SuppressWarnings("unchecked")
    Map<String, Object> card = (Map<String, Object>) array(export, "cards").getFirst();
    card.put("badges", obj("comments", comments));
    return export;
  }

  /** {@code levels} tableaux imbriqués autour d'une chaîne. */
  public static Object arrays(int levels) {
    Object value = "x";
    for (int i = 0; i < levels; i++) {
      value = arr(value);
    }
    return value;
  }

  /** Champs de l'export recopiés tels quels dans la donnée d'une activité. */
  public static List<String> places() {
    return List.of(
        "data.old.name", "data.card.name", "data.card.due", "member.fullName", "data.list.name");
  }

  /** Export à une carte et une action, dont {@code place} porte {@code levels} niveaux. */
  public static Map<String, Object> nested(String place, int levels) {
    Object deep = arrays(levels);
    Map<String, Object> action =
        switch (place) {
          case "data.old.name" -> action("updateCard", obj("old", obj("name", deep)));
          case "data.card.name" ->
              onCard(action("updateCard", obj("old", obj("name", "a"))), "name", deep);
          case "data.card.due" ->
              onCard(action("updateCard", obj("old", obj("due", "a"))), "due", deep);
          case "member.fullName" -> {
            Map<String, Object> added = action("addMemberToCard", obj());
            added.put("member", obj("fullName", deep));
            yield added;
          }
          case "data.list.name" -> action("createCard", obj("list", obj("name", deep)));
          default -> throw new IllegalArgumentException(place);
        };
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action);
    return export;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> onCard(Map<String, Object> action, String key, Object value) {
    ((Map<String, Object>) ((Map<String, Object>) action.get("data")).get("card")).put(key, value);
    return action;
  }
}

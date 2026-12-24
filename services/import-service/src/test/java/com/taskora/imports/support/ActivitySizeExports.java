package com.taskora.imports.support;

import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;

import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exports aux bornes de la donnée d'activité : 4 Mio d'octets UTF-8 du JSON envoyé à board,
 * échappements compris (décision du 23/12/2026). Les tailles sont mesurées avec le même {@link
 * JsonMapper} par défaut que l'envoi.
 */
public final class ActivitySizeExports {
  public static final int LIMIT = 4 * Exports.MIB;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ActivitySizeExports() {}

  /** Octets du JSON d'une donnée d'activité, tel qu'envoyé. */
  public static int sent(Object data) {
    return JSON.writeValueAsBytes(data).length;
  }

  /** Texte fait surtout de {@code unit} dont le JSON, guillemets exclus, pèse {@code bytes}. */
  public static String text(String unit, int bytes) {
    int cost = sent(unit) - 2;
    return unit.repeat(bytes / cost) + "a".repeat(bytes % cost);
  }

  private static Map<String, Object> withAction(Map<String, Object> action) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action);
    return export;
  }

  /** Activité {@code member_added}, donnée {@code {"name": name}}. */
  public static Map<String, Object> member(String name) {
    Map<String, Object> added = action("addMemberToCard", obj());
    added.put("member", obj("fullName", name));
    return withAction(added);
  }

  /**
   * Donnée {@code {"name":…}} dont le JSON pèse exactement {@code bytes}, faite de {@code unit}.
   */
  public static String nameFor(String unit, int bytes) {
    return text(unit, bytes - sent(obj("name", "")));
  }

  /** Activité {@code renamed}, donnée {@code {"from": from, "to": to}}. */
  public static Map<String, Object> renamed(Object from, Object to) {
    Map<String, Object> action = action("updateCard", obj("old", obj("name", from)));
    @SuppressWarnings("unchecked")
    Map<String, Object> data = (Map<String, Object>) action.get("data");
    data.put("card", obj("id", Exports.CARD_ID, "name", to));
    return withAction(action);
  }

  /** Activité {@code moved}, donnée {@code {"from": from, "to": to}}. */
  public static Map<String, Object> moved(String from, String to) {
    return withAction(
        action("updateCard", obj("listBefore", obj("name", from), "listAfter", obj("name", to))));
  }

  /** Activité {@code label_added}, donnée {@code {"name": name, "color": "#…"}}. */
  public static Map<String, Object> label(String name) {
    return withAction(action("addLabelToCard", obj("label", obj("name", name))));
  }

  /** Activité {@code renamed} dont {@code from} est un tableau de {@code n} textes. */
  public static Map<String, Object> renamedArray(int n, String item) {
    List<Object> from = arr();
    for (int i = 0; i < n; i++) {
      from.add(item);
    }
    return renamed(from, "x");
  }

  /** Activité {@code renamed} dont {@code from} est un objet de {@code n} clés longues. */
  public static Map<String, Object> renamedKeys(int n, int keyLength) {
    Map<String, Object> from = obj();
    for (int i = 0; i < n; i++) {
      from.put(i + "k".repeat(keyLength), 0);
    }
    return renamed(from, "x");
  }

  /** La mesure SC-IMPORT-050 : un nom de 9 M de « é », repris par {@code times} activités. */
  public static Map<String, Object> measured(int times) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "members").add(obj("id", Exports.MEMBER_ID, "fullName", "é".repeat(9_000_000)));
    for (int i = 0; i < times; i++) {
      array(export, "actions").add(action("addMemberToCard", obj("idMember", Exports.MEMBER_ID)));
    }
    return export;
  }
}

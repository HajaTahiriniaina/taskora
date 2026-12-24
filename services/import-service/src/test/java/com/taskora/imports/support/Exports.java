package com.taskora.imports.support;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exports Trello synthétiques, sous la forme neutre reçue par le domaine (Map/List), et leur
 * sérialisation. Aucune donnée réelle.
 */
public final class Exports {
  public static final String LIST_ID = "5f0000000000000000000001";
  public static final String CARD_ID = "5f0000000000000000000002";
  public static final String MEMBER_ID = "5f0000000000000000000003";
  public static final String LABEL_ID = "5f0000000000000000000004";
  public static final int MIB = 1024 * 1024;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private Exports() {}

  /** Objet JSON ordonné et modifiable ({@code clé, valeur, …}). */
  public static Map<String, Object> obj(Object... pairs) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      out.put((String) pairs[i], pairs[i + 1]);
    }
    return out;
  }

  public static List<Object> arr(Object... items) {
    return new ArrayList<>(Arrays.asList(items));
  }

  /** Export minimal : une liste, aucune carte. */
  public static Map<String, Object> export(String name) {
    return obj(
        "name", name,
        "lists", arr(obj("id", LIST_ID, "name", "À faire", "pos", 1)),
        "cards", arr(),
        "labels", arr(),
        "members", arr(),
        "checklists", arr(),
        "actions", arr());
  }

  public static Map<String, Object> card(String id, int idShort) {
    return obj(
        "id", id,
        "idList", LIST_ID,
        "idShort", idShort,
        "name", "Carte " + idShort,
        "pos", idShort,
        "attachments", arr());
  }

  @SuppressWarnings("unchecked")
  public static List<Object> array(Map<String, Object> export, String name) {
    return (List<Object>) export.get(name);
  }

  /** Export à une carte. */
  public static Map<String, Object> oneCard() {
    Map<String, Object> export = export("Une carte");
    array(export, "cards").add(card(CARD_ID, 1));
    return export;
  }

  /** Checklist de {@code n} éléments attachée à la carte {@code cardId}. */
  public static Map<String, Object> checklist(String cardId, int n) {
    List<Object> items = arr();
    for (int i = 0; i < n; i++) {
      items.add(obj("name", "e", "pos", i, "state", "incomplete"));
    }
    return obj("idCard", cardId, "checkItems", items);
  }

  /** Fichier déposé sur Trello. */
  public static Map<String, Object> upload(Object id, Object bytes) {
    return obj(
        "id",
        id,
        "name",
        "f.pdf",
        "bytes",
        bytes,
        "isUpload",
        true,
        "url",
        "https://trello.com/1/cards/" + CARD_ID + "/attachments/" + MEMBER_ID + "/download/f.pdf");
  }

  public static Map<String, Object> action(String type, Map<String, Object> data) {
    data.put("card", obj("id", CARD_ID));
    return obj("type", type, "date", "2025-01-02T10:00:00.000Z", "data", data);
  }

  public static byte[] bytes(Object json) {
    return JSON.writeValueAsBytes(json);
  }

  /** L'export, complété par un champ ignoré jusqu'à la taille exacte. */
  public static byte[] padded(Map<String, Object> export, int size) {
    String json = JSON.writeValueAsString(export);
    String head = json.substring(0, json.length() - 1) + ",\"remplissage\":\"";
    byte[] start = head.getBytes(StandardCharsets.UTF_8);
    byte[] out = new byte[size];
    Arrays.fill(out, (byte) 'a');
    System.arraycopy(start, 0, out, 0, start.length);
    out[size - 2] = '"';
    out[size - 1] = '}';
    return out;
  }
}

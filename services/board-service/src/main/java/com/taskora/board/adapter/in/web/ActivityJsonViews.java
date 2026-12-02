package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ActivityPageView;
import com.taskora.board.application.port.in.ActivityView;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Corps JSON de l'historique, comme {@code Presenter::activity} de Symfony ({@code {id, type, data,
 * actor, createdAt}}) : {@code data} est {@code (object) $a->getData()}, donc toujours un objet
 * JSON ({@code {}} pour une entrée sans donnée stockée {@code []}), relu tel que stocké.
 */
final class ActivityJsonViews {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ActivityJsonViews() {}

  static Map<String, @Nullable Object> page(ActivityPageView page) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("items", page.items().stream().map(ActivityJsonViews::item).toList());
    out.put("hasMore", page.hasMore());
    return out;
  }

  private static Map<String, @Nullable Object> item(ActivityView activity) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", activity.id());
    out.put("type", activity.type());
    out.put("data", data(activity.dataJson()));
    out.put("actor", CardJsonViews.actor(activity.actor()));
    out.put("createdAt", JsonViews.date(activity.createdAt()));
    return out;
  }

  /** {@code (object)} de PHP : un objet reste un objet, une liste devient un objet indexé. */
  static JsonNode data(String stored) {
    JsonNode node;
    try {
      node = JSON.readTree(stored);
    } catch (RuntimeException e) {
      return JSON.createObjectNode();
    }
    if (node.isObject()) {
      return node;
    }
    ObjectNode out = JSON.createObjectNode();
    if (node.isArray()) {
      for (int i = 0; i < node.size(); i++) {
        out.set(Integer.toString(i), node.get(i));
      }
    }
    return out;
  }
}

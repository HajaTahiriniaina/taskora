package com.taskora.notification.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * SC-NOTIF-008 — les contrats de notification-service listent les 10 opérations publiques et
 * l'opération interne avec leur {@code x-tranche} ; T0 n'en sert aucune ; les références vers
 * {@code symfony.internal.yaml} se résolvent.
 *
 * <p>Vert dès l'étape 1 (justifié) : le test porte sur les contrats publiés par BackAli, pas sur du
 * code ; il les protège contre une modification involontaire.
 */
class ContractCoverageTest {
  private static final Path DIR = Path.of("..", "..", "docs", "contracts", "openapi");
  private static final List<String> METHODS =
      List.of("get", "head", "post", "put", "patch", "delete", "options");

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load(String file) throws IOException {
    try (Reader r = Files.newBufferedReader(DIR.resolve(file))) {
      return (Map<String, Object>) new Yaml().load(r);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, String> operations(Map<String, Object> doc) {
    Map<String, String> out = new LinkedHashMap<>();
    Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
    for (Map.Entry<String, Object> p : paths.entrySet()) {
      Map<String, Object> item = (Map<String, Object>) p.getValue();
      for (String m : METHODS) {
        if (item.get(m) instanceof Map<?, ?> op) {
          out.put((String) op.get("operationId"), String.valueOf(op.get("x-tranche")));
        }
      }
    }
    return out;
  }

  @Test
  @DisplayName("SC-NOTIF-008 — 10 opérations publiques avec leur x-tranche, aucune servie en T0")
  void publicOperations() throws IOException {
    Map<String, Object> doc = load("notification-service.yaml");
    assertThat(operations(doc))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "listNotifications", "T1",
                "countUnreadNotifications", "T1",
                "markAllNotificationsRead", "T1",
                "markNotificationRead", "T1",
                "deleteNotification", "T1",
                "getPushConfig", "T2",
                "subscribePush", "T2",
                "unsubscribePush", "T2",
                "removePushDevice", "T2",
                "sendTestPush", "T2"));
    @SuppressWarnings("unchecked")
    Map<String, Object> t0 =
        (Map<String, Object>) ((Map<String, Object>) doc.get("x-tranches")).get("T0");
    assertThat((List<?>) t0.get("routes")).as("T0 ne sert aucune route").isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-008 — 1 opération interne, en T3")
  void internalOperations() throws IOException {
    assertThat(operations(load("notification-service.internal.yaml")))
        .containsExactlyInAnyOrderEntriesOf(Map.of("createNotifications", "T3"));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-008 — chaque référence vers symfony.internal.yaml se résout (pointeur JSON)")
  void symfonyReferencesResolve() throws IOException {
    Map<String, Object> internal = load("notification-service.internal.yaml");
    Map<String, Object> symfony = load("symfony.internal.yaml");
    List<String> refs = new ArrayList<>();
    collectRefs(internal, refs);
    List<String> external =
        refs.stream().filter(r -> r.startsWith("symfony.internal.yaml#")).toList();
    assertThat(external).isNotEmpty();
    for (String ref : external) {
      assertThat(resolve(symfony, ref.substring(ref.indexOf('#') + 1))).as(ref).isNotNull();
    }
  }

  private static void collectRefs(Object node, List<String> out) {
    if (node instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> e : map.entrySet()) {
        if ("$ref".equals(e.getKey()) && e.getValue() instanceof String s) {
          out.add(s);
        } else {
          collectRefs(e.getValue(), out);
        }
      }
    } else if (node instanceof List<?> list) {
      for (Object o : list) {
        collectRefs(o, out);
      }
    }
  }

  private static Object resolve(Object root, String pointer) {
    Object node = root;
    for (String raw : pointer.substring(1).split("/")) {
      String token = raw.replace("~1", "/").replace("~0", "~");
      if (!(node instanceof Map<?, ?> map) || !map.containsKey(token)) {
        // SnakeYAML lit les codes de statut non cités comme des entiers.
        if (node instanceof Map<?, ?> map2 && token.matches("\\d+")) {
          Integer code = Integer.valueOf(token);
          if (map2.containsKey(code)) {
            node = map2.get(code);
            continue;
          }
        }
        return null;
      }
      node = map.get(token);
    }
    return node;
  }
}

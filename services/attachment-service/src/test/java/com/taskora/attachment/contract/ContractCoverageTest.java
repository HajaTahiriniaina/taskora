package com.taskora.attachment.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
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
 * SC-ATTACH-018 (contrat) — les contrats d'attachment-service listent les 9 opérations publiques et
 * les 3 internes avec leur {@code x-tranche} ; T0 n'en sert aucune ; les références de {@code
 * attachment-service.internal.yaml} vers {@code symfony.internal.yaml} se résolvent.
 *
 * <p>Vert dès l'étape 1 (justifié) : le test porte sur les contrats publiés par BackAli, pas sur du
 * code ; il protège ces contrats contre une modification involontaire.
 */
class ContractCoverageTest {
  private static final Path DIR = Path.of("..", "..", "docs", "contracts", "openapi");
  private static final List<String> METHODS =
      List.of("get", "head", "post", "put", "patch", "delete", "options");

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load(String file) throws IOException {
    try (Reader r = Files.newBufferedReader(DIR.resolve(file), StandardCharsets.UTF_8)) {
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
  @DisplayName("SC-ATTACH-018 — 9 opérations publiques avec leur x-tranche (T1 à T3), aucune en T0")
  void publicOperations() throws IOException {
    Map<String, Object> doc = load("attachment-service.yaml");
    assertThat(operations(doc))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "deliverUpload", "T1",
                "deliverUploadHead", "T1",
                "getAttachmentContent", "T1",
                "listCardAttachments", "T2",
                "uploadCardAttachment", "T2",
                "renameAttachment", "T2",
                "deleteAttachment", "T2",
                "uploadRichTextFile", "T2",
                "getAttachmentPreview", "T3"));
    @SuppressWarnings("unchecked")
    Map<String, Object> t0 =
        (Map<String, Object>) ((Map<String, Object>) doc.get("x-tranches")).get("T0");
    assertThat((List<?>) t0.get("routes")).as("T0 ne sert aucune route").isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-018 — 3 opérations internes, toutes en T4")
  void internalOperations() throws IOException {
    assertThat(operations(load("attachment-service.internal.yaml")))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "ensureThumbnail", "T4",
                "inspectStorageObjects", "T4",
                "releaseStorageKeys", "T4"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — chaque référence vers symfony.internal.yaml se résout (pointeur JSON)")
  void symfonyReferencesResolve() throws IOException {
    Map<String, Object> internal = load("attachment-service.internal.yaml");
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

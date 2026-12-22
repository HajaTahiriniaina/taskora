package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.PhpOracle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-018 (IF13) — {@code historyEntries} : les 16 types d'action de l'export de référence et
 * les cas limites de t0-cases.json, entrée par entrée, contre le vrai PHP.
 */
class TrelloHistoryMappingOracleTest {
  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> actions() {
    Map<String, Object> reference = (Map<String, Object>) PhpOracle.export("reference");
    List<Map<String, Object>> out =
        new ArrayList<>((List<Map<String, Object>>) reference.get("actions"));
    for (JsonNode extra : PhpOracle.cases().get("history").get("extra")) {
      out.add((Map<String, Object>) PhpOracle.java(extra));
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, String> memberNames() {
    Map<String, Object> reference = (Map<String, Object>) PhpOracle.export("reference");
    Map<String, String> names = new LinkedHashMap<>();
    for (Map<String, Object> m : (List<Map<String, Object>>) reference.get("members")) {
      Object full = m.get("fullName");
      Object user = m.get("username");
      names.put(
          (String) m.get("id"),
          full != null ? (String) full : user != null ? (String) user : "Membre Trello");
    }
    return names;
  }

  @Test
  @DisplayName("SC-IMPORT-018 historyEntries() : mêmes entrées, même ordre, mêmes charges que PHP")
  void sameAsPhp() {
    List<JsonNode> oracle = PhpOracle.results("t0-history.json");
    List<Map<String, Object>> actions = actions();
    assertThat(actions).as("une entrée d'oracle par action").hasSameSizeAs(oracle);
    Map<String, String> names = memberNames();
    for (int i = 0; i < actions.size(); i++) {
      List<List<Object>> expected = new ArrayList<>();
      for (JsonNode e : oracle.get(i).get("result")) {
        expected.add(List.of(e.get(0).asString(), PhpOracle.javaEmptyAsMap(e.get(1))));
      }
      List<List<Object>> actual = new ArrayList<>();
      for (TrelloHistoryMapper.Entry e :
          TrelloHistoryMapper.historyEntries(actions.get(i), names)) {
        actual.add(List.of(e.type(), PhpOracle.canonical(e.data())));
      }
      assertThat(actual).as("action %d : %s", i, actions.get(i)).isEqualTo(expected);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-018 l'export de référence couvre tous les types d'activité du contrat")
  void referenceCoversActivityTypes() {
    List<String> types = new ArrayList<>();
    for (JsonNode r : PhpOracle.results("t0-history.json")) {
      r.get("result").forEach(e -> types.add(e.get(0).asString()));
    }
    assertThat(types)
        .contains(
            "created",
            "moved",
            "completed",
            "reopened",
            "due_set",
            "due_removed",
            "renamed",
            "description",
            "member_added",
            "member_removed",
            "attachment",
            "label_added",
            "label_removed",
            "checklist_done",
            "checklist_undone");
  }
}

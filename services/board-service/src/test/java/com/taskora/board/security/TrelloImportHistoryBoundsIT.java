package com.taskora.board.security;

import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-045 — commande forgée au-delà de la borne des valeurs d'historique : 400. */
class TrelloImportHistoryBoundsIT extends ImportApiTestBase {
  @Test
  @DisplayName("SC-IMPORT-045 — 150 000 objets {\"a\":0} dans une activité : 400, rien d'écrit")
  @SuppressWarnings("unchecked")
  void historyValuesOverTheBound() {
    Map<String, Object> command = ImportCommands.small();
    Map<String, Object> activity =
        (Map<String, Object>) ((List<Object>) command.get("activities")).getFirst();
    activity.put("type", "renamed");
    activity.put(
        "data",
        ImportCommands.obj(
            "from",
            new ArrayList<>(Collections.nCopies(150_000, ImportCommands.obj("a", 0))),
            "to",
            "x"));
    Map<String, Object> before = everything();
    assertStatus(apply(command), 400);
    assertNothingWritten(before);
  }
}

package com.taskora.notification.contract;

import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.NotificationWebTestBase;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-RETRAIT-015 — notifications et abonnements <b>écrits par Symfony</b> (lignes figées), relus et
 * modifiés par notification-service seul ; chaque réponse est comparée à celle que Symfony a donnée
 * sur ces mêmes données (contract-golden/symfony-notification.json).
 */
class SymfonyDataContractIT extends NotificationWebTestBase {

  @Test
  @DisplayName(
      "SC-RETRAIT-015 SC-NOTIF-029 — écritures de Symfony : relues, lues, supprimées et réabonnées"
          + " avec les mêmes réponses")
  void symfonyDataIsReadAndModifiedIdentically() throws Exception {
    JsonNode golden = Golden.read("symfony-notification.json");
    Map<String, String> tokens = new LinkedHashMap<>();
    golden
        .get("actors")
        .properties()
        .forEach(a ->
            tokens.put(
                a.getKey(),
                Jwt.identity(
                    a.getValue().get("email").asString(), a.getValue().get("id").asInt())));
    try (Connection db = NotificationDatabase.rootConnection()) {
      Golden.load(db, golden.get("dataset"));
      Golden.assertSame(
          golden.get("observations"),
          NotificationCorpus.run("http://localhost:" + port, tokens, golden.get("ids"), db));
    }
  }
}

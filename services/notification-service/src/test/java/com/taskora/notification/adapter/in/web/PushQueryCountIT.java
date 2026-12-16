package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Nombre et nature des requêtes SQL de T2 sur {@code push_subscription} (N-ADR-2 point 2). */
class PushQueryCountIT extends PushConfiguredTestBase {

  /** Premier mot de chaque requête sur {@code push_subscription}, en majuscules. */
  private static List<String> verbs() {
    return pushStatements().stream()
        .map(s -> s.strip().split("\\s+", 2)[0].toUpperCase(Locale.ROOT))
        .toList();
  }

  @Test
  @DisplayName("SC-PUSH-001 GET /api/push : une requête sur push_subscription (aucun N+1)")
  void listIsOneQuery() {
    for (int i = 0; i < 6; i++) {
      device(800 + i, BOB, fcm("liste-" + i), "2026-12-01 10:00:0" + i);
    }
    SqlInstrumentation.reset();
    assertThat(jsonOk(config(BOB)).get("devices").size()).isEqualTo(6);
    assertThat(verbs()).containsExactly("SELECT");
  }

  @Test
  @DisplayName("SC-PUSH-001 abonnement neuf : UPDATE (0 ligne), INSERT, puis SELECT id")
  void newSubscription() {
    SqlInstrumentation.reset();
    idOf(subscribe(BOB, subscription(fcm("requetes-neuf"))));
    assertThat(verbs()).containsExactly("UPDATE", "INSERT", "SELECT");
  }

  @Test
  @DisplayName("SC-PUSH-004 abonnement connu : UPDATE (1 ligne), puis SELECT id")
  void knownSubscription() {
    device(811, ALICE, fcm("requetes-connu"), "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    idOf(subscribe(BOB, subscription(fcm("requetes-connu"))));
    assertThat(verbs()).containsExactly("UPDATE", "SELECT");
  }

  @Test
  @DisplayName(
      "SC-PUSH-004 réabonnement identique (aucune valeur changée) : lignes trouvées, aucun INSERT")
  void identicalResubscription() {
    idOf(subscribe(BOB, subscription(fcm("requetes-identique"))));
    SqlInstrumentation.reset();
    idOf(subscribe(BOB, subscription(fcm("requetes-identique"))));
    assertThat(verbs()).containsExactly("UPDATE", "SELECT");
  }

  @Test
  @DisplayName("SC-PUSH-008 désabonnement : une seule requête, DELETE borné au compte courant")
  void unsubscribeIsOneDelete() {
    device(812, ALICE, fcm("requetes-desabo"), "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    assertThat(unsubscribe(BOB, endpointBody(fcm("requetes-desabo"))).statusCode()).isEqualTo(204);
    assertThat(verbs()).containsExactly("DELETE");
    assertThat(pushStatements().getFirst()).contains("user_id");
  }

  @Test
  @DisplayName(
      "SC-PUSH-008 retrait inexistant et d'un autre : mêmes requêtes, DELETE borné au compte")
  void removalMissingEqualsSomeoneElses() {
    device(813, ALICE, fcm("requetes-retrait"), "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    assertError(remove(BOB, "819"), 404, DEVICE_NOT_FOUND);
    List<String> missing = pushStatements();
    SqlInstrumentation.reset();
    assertError(remove(BOB, "813"), 404, DEVICE_NOT_FOUND);
    assertThat(pushStatements()).isEqualTo(missing);
    assertThat(verbs()).containsExactly("DELETE");
    assertThat(pushStatements().getFirst()).contains("user_id");
  }
}

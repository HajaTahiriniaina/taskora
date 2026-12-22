package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-PUSH-008 (critique, IDOR) — {@code DELETE /api/push/devices/{id}}. */
class PushDeviceRemovalIT extends PushConfiguredTestBase {
  private static final int BOB_DEVICE = 6;
  private static final int ALICE_DEVICE = 762;
  private static final int MISSING = 769;
  private List<Map<String, Object>> before;

  @BeforeEach
  void devices() {
    device(BOB_DEVICE, BOB, fcm("retrait-bob"), "2026-12-01 10:00:00");
    device(ALICE_DEVICE, ALICE, fcm("retrait-alice"), "2026-12-01 10:00:00");
    before = rows();
    SqlInstrumentation.reset();
  }

  @Test
  @DisplayName(
      "SC-PUSH-008 retrait de mon appareil : 204 sans corps, ligne supprimée, les autres intactes")
  void removeMine() {
    Response r = remove(BOB, String.valueOf(BOB_DEVICE));
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
    assertThat(r.asString()).isEmpty();
    assertThat(exists(BOB_DEVICE)).isFalse();
    assertThat(exists(ALICE_DEVICE)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-PUSH-008 appareil d'Alice : 404 « Appareil introuvable. », ligne d'Alice inchangée")
  void removeSomeoneElses() {
    assertError(remove(BOB, String.valueOf(ALICE_DEVICE)), 404, DEVICE_NOT_FOUND);
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 appareil inexistant : 404 « Appareil introuvable. »")
  void removeMissing() {
    assertError(remove(BOB, String.valueOf(MISSING)), 404, DEVICE_NOT_FOUND);
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "id {0}")
  @ValueSource(strings = {"769", "0", "06", "2147483648", "99999999999"})
  @DisplayName(
      "SC-PUSH-008 d'un autre, inexistant ou non canonique : même statut, même corps, même"
          + " Content-Type, même Cache-Control")
  void indistinguishable(String id) {
    Response reference = remove(BOB, String.valueOf(ALICE_DEVICE));
    Response r = remove(BOB, id);
    assertError(reference, 404, DEVICE_NOT_FOUND);
    assertThat(r.statusCode()).isEqualTo(reference.statusCode());
    assertThat(r.asString()).isEqualTo(reference.asString());
    assertThat(r.getHeader("Content-Type")).isEqualTo(reference.getHeader("Content-Type"));
    assertThat(r.getHeader("Cache-Control"))
        .isEqualTo("no-cache, private")
        .isEqualTo(reference.getHeader("Cache-Control"));
    assertThat(r.getHeader("WWW-Authenticate")).isNull();
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 « 06 » ne retire pas mon appareil 6 (N-DV-10)")
  void paddedIdDoesNotRemoveMine() {
    assertError(remove(BOB, "06"), 404, DEVICE_NOT_FOUND);
    assertThat(exists(BOB_DEVICE)).isTrue();
  }

  @ParameterizedTest(name = "id {0}")
  @ValueSource(strings = {"0", "06", "2147483648", "99999999999"})
  @DisplayName(
      "SC-PUSH-008 identifiant \\d+ non canonique : 404 sans aucune requête sur push_subscription")
  void nonCanonicalWithoutQuery(String id) {
    Response r = remove(BOB, id);
    assertThat(pushStatements()).isEmpty();
    assertError(r, 404, DEVICE_NOT_FOUND);
  }

  @ParameterizedTest(name = "segment « {0} »")
  @ValueSource(strings = {"abc", "-1", "1x", "%20", ""})
  @DisplayName(
      "SC-PUSH-008 (N-DV-10) segment hors \\d+ : 404 « Appareil introuvable. » sans jeton, sans SQL")
  void outsideDigitsWithoutToken(String segment) {
    SqlInstrumentation.reset();
    Response r = http().delete(DEVICES + segment);
    assertThat(SqlInstrumentation.statements()).isEmpty();
    assertError(r, 404, DEVICE_NOT_FOUND);
    assertThat(r.getHeader("WWW-Authenticate")).isNull();
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 inexistant et d'un autre : même nombre de requêtes SQL")
  void sameNumberOfQueries() {
    SqlInstrumentation.reset();
    assertError(remove(BOB, String.valueOf(MISSING)), 404, DEVICE_NOT_FOUND);
    int missing = SqlInstrumentation.statements().size();
    int missingOnTable = pushStatements().size();
    SqlInstrumentation.reset();
    assertError(remove(BOB, String.valueOf(ALICE_DEVICE)), 404, DEVICE_NOT_FOUND);
    assertThat(SqlInstrumentation.statements()).hasSize(missing);
    assertThat(pushStatements()).hasSize(missingOnTable);
  }
}

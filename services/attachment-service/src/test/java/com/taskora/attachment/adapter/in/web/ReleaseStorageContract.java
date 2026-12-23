package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-ATTACH-062 — libération, commune aux deux pilotes. */
abstract class ReleaseStorageContract extends T4WebTestBase {
  private static final byte[] BYTES = "objet".getBytes(StandardCharsets.US_ASCII);

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private String stored(String name) {
    String key = T1Data.key(name);
    storage().store().put(key, BYTES);
    return key;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-062 clés présentes, absentes, en double et hors motif : compteurs distincts, hors motif jamais transmises, reçu en UTC")
  void mixedKeys() {
    String present = stored("a.pdf");
    String other = stored("b.pdf");
    String kept = stored("garde.pdf");
    // Hors motif mais présente : Symfony la supprimerait, attachment-service ne la transmet pas.
    String legacy = "legacy/x" + T1Data.key("l").substring(8, 40) + ".png";
    storage().store().put(legacy, BYTES);
    String absent = T1Data.key("absent.pdf");
    String eventId = newEventId();

    Resp r =
        release(
            eventId, List.of(present, present, absent, other, "../x", "../x", "/etc/x", legacy));

    assertReleased(r, 3, 3);
    assertThat(storage().exists(present)).isFalse();
    assertThat(storage().exists(other)).isFalse();
    assertThat(storage().exists(kept)).isTrue();
    assertThat(storage().exists(legacy)).isTrue();
    assertThat(T4Storage.keys()).containsOnly(present, absent, other);
    Map<String, Object> receipt =
        AttachmentDatabase.query(
                "SELECT type, TIMESTAMPDIFF(SECOND, received_at, UTC_TIMESTAMP(6)) AS age"
                    + " FROM attachment.internal_event_receipt WHERE event_id = ?",
                eventId)
            .getFirst();
    assertThat(receipt.get("type")).isEqualTo("StorageKeysReleased");
    assertThat(Math.abs(((Number) receipt.get("age")).longValue())).isLessThan(120);
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-062 rejeu du même eventId, casse différente comprise : 200 {0, 0} sans appel au stockage")
  void replay() {
    String first = stored("a.pdf");
    String eventId = newEventId();
    assertReleased(release(eventId.toUpperCase(Locale.ROOT), List.of(first)), 1, 0);
    assertThat(receipts(eventId)).as("reçu en minuscules").isEqualTo(1);
    String second = stored("b.pdf");
    T4Storage.reset();

    assertReleased(release(eventId, List.of(first, second, "../x")), 0, 0);
    assertReleased(release(eventId.toUpperCase(Locale.ROOT), List.of(second)), 0, 0);

    assertThat(T4Storage.calls()).isEmpty();
    assertThat(storage().exists(second)).isTrue();
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-ATTACH-062 que des clés hors motif : {0, n}, aucune transmise, reçu écrit")
  void onlyOutOfPattern() {
    String eventId = newEventId();
    assertReleased(release(eventId, List.of("../x", "/etc/x", "legacy/x.png")), 0, 3);
    assertThat(T4Storage.keys()).isEmpty();
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  /** {@code n} clés dont celles des rangs donnés existent. */
  private List<String> many(int n, int... existing) {
    List<String> keys =
        new ArrayList<>(IntStream.range(0, n).mapToObj(i -> T1Data.key("m.pdf")).toList());
    for (int i : existing) {
      storage().store().put(keys.get(i), BYTES);
    }
    return keys;
  }

  private void releasesAll(int n, int... existing) {
    List<String> keys = many(n, existing);
    assertReleased(release(newEventId(), keys), n, 0);
    for (int i : existing) {
      assertThat(storage().exists(keys.get(i))).as("rang %d", i).isFalse();
    }
    assertThat(T4Storage.keys()).containsAll(keys);
  }

  @Test
  @DisplayName("SC-ATTACH-062 une seule clé")
  void oneKey() {
    releasesAll(1, 0);
  }

  @Test
  @DisplayName("SC-ATTACH-062 1 001 clés : deux lots, tout supprimé")
  void thousandAndOne() {
    releasesAll(1001, 0, 999, 1000);
  }

  @Test
  @DisplayName("SC-ATTACH-062 5 000 clés : tout supprimé")
  void fiveThousand() {
    releasesAll(5000, 0, 999, 1000, 4999);
  }

  private void refused(String body, String expected) {
    T4Storage.reset();
    long before = allReceipts();
    Resp r = internal(RELEASE, body);
    String label = body.length() > 100 ? body.substring(0, 100) : body;
    assertThat(r.status()).as(label).isEqualTo(400);
    assertThat(r.text()).as(label).isEqualTo(expected);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(T4Storage.calls()).as(label).isEmpty();
    assertThat(allReceipts()).as(label).isEqualTo(before);
  }

  private static long allReceipts() {
    return AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.internal_event_receipt");
  }

  @Test
  @DisplayName("SC-ATTACH-062 corps vide ou non objet → 400 « JSON invalide. », sans effet")
  void invalidJson() {
    for (String body : List.of("", "[]", "\"a\"", "12", "null", "{")) {
      refused(body, INVALID_JSON);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-062 champ inconnu → 400 « Le champ \"extra\" est inconnu. », avant tout autre contrôle")
  void unknownField() {
    String unknown = "{\"error\":\"Le champ \\u0022extra\\u0022 est inconnu.\"}";
    refused("{\"extra\":1}", unknown);
    refused("{\"eventId\":\"" + newEventId() + "\",\"keys\":[\"a\"],\"extra\":null}", unknown);
  }

  @Test
  @DisplayName("SC-ATTACH-062 eventId absent ou invalide → 400 au message exact, sans effet")
  void eventId() {
    refused("{}", EVENT_REQUIRED);
    refused("{\"keys\":[\"a\"]}", EVENT_REQUIRED);
    refused("{\"eventId\":null,\"keys\":[\"a\"]}", EVENT_REQUIRED);
    String uuid = newEventId();
    for (String bad :
        List.of(
            "12",
            "\"\"",
            "\"abc\"",
            "\"" + uuid.replace("-", "") + "\"",
            "\"" + uuid + "\\n\"",
            "\"{" + uuid + "}\"",
            "\"1-1-1-1-1\"",
            "[\"" + uuid + "\"]")) {
      refused("{\"eventId\":" + bad + ",\"keys\":[\"a\"]}", EVENT_INVALID);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-062 keys absent, ou invalide (5 001 compris) → 400 au message exact, sans effet")
  void keys() {
    String head = "{\"eventId\":\"" + newEventId() + "\"";
    refused(head + "}", KEYS_REQUIRED);
    refused(head + ",\"keys\":null}", KEYS_REQUIRED);
    for (String bad :
        List.of(
            "\"a\"",
            "{\"0\":\"a\"}",
            "[]",
            "[1]",
            "[null]",
            "[\"\"]",
            "[\"a\",[\"b\"]]",
            "[\"" + "a".repeat(256) + "\"]")) {
      refused(head + ",\"keys\":" + bad + "}", KEYS_INVALID);
    }
    String key = stored("limite.pdf");
    refused(
        head + ",\"keys\":" + json(java.util.Collections.nCopies(5001, key)) + "}", KEYS_INVALID);
    assertThat(storage().exists(key)).isTrue();
  }

  @Test
  @DisplayName("SC-ATTACH-062 255 points de code admis (hors motif, comptée) ; doublons admis")
  void longestKey() {
    assertReleased(release(newEventId(), List.of("😀".repeat(255), "a", "a")), 0, 2);
  }
}

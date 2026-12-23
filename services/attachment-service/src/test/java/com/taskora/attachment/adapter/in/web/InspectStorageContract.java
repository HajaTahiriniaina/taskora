package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-ATTACH-061 — inspection, commun aux deux pilotes. */
abstract class InspectStorageContract extends T4WebTestBase {
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private JsonNode objects(Resp r) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    JsonNode body = r.json();
    assertThat(body.size()).isEqualTo(1);
    JsonNode objects = body.get("objects");
    assertThat(objects.isObject()).as("objects est un objet : %s", r.text()).isTrue();
    return objects;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 objets présents {type, size}, absents et hors motif null, clé numérique comprise : une entrée par clé, aucun appel pour les clés hors motif")
  void presentAbsentAndOutOfPattern() {
    byte[] png = com.taskora.attachment.support.T2Images.png(20, 10);
    String present = T1Data.key("image.png");
    storage().store().put(present, png);
    String empty = T1Data.key("vide.bin");
    storage().store().put(empty, new byte[0]);
    String absent = T1Data.key("absent.pdf");
    List<String> outside =
        List.of(
            "../x", "/etc/passwd", "legacy/x.png", "123", present + "\n", "/uploads/" + present);
    List<String> keys = new ArrayList<>(List.of(present, empty, absent));
    keys.addAll(outside);
    long writesBefore = writes();

    JsonNode objects = objects(inspect(keys));

    assertThat(objects.size()).isEqualTo(keys.size());
    assertThat(objects.get(present).size()).isEqualTo(2);
    assertThat(objects.get(present).get("size").asLong()).isEqualTo(png.length);
    assertThat(objects.get(present).get("size").isIntegralNumber()).isTrue();
    assertThat(objects.get(present).get("type").asString()).isNotBlank();
    assertThat(objects.get(empty).get("size").asLong()).isZero();
    assertThat(objects.get(absent).isNull()).isTrue();
    for (String key : outside) {
      assertThat(objects.has(key)).as(key).isTrue();
      assertThat(objects.get(key).isNull()).as(key).isTrue();
    }
    assertThat(T4Storage.keys()).containsExactlyInAnyOrder(present, empty, absent);
    assertThat(T4Storage.calls()).extracting(T4Storage.Call::method).containsOnly("info");
    assertThat(writes()).isEqualTo(writesBefore);
  }

  private static long writes() {
    return T1Instrumentation.statements().stream()
        .filter(s ->
            s.stripLeading()
                .toLowerCase(java.util.Locale.ROOT)
                .matches("(?s)(insert|update|delete).*"))
        .count();
  }

  @Test
  @DisplayName("SC-ATTACH-061 50 clés : 50 entrées ; 255 points de code admis (hors motif → null)")
  void limits() {
    List<String> fifty =
        IntStream.range(0, 50).mapToObj(i -> "2026/12/" + HEX + "/f" + i + ".pdf").toList();
    assertThat(objects(inspect(fifty)).size()).isEqualTo(50);

    String accented = "é".repeat(255);
    String supplementary = "😀".repeat(255);
    JsonNode objects = objects(inspect(List.of(accented, supplementary)));
    assertThat(objects.get(accented).isNull()).isTrue();
    assertThat(objects.get(supplementary).isNull()).isTrue();
  }

  @Test
  @DisplayName("SC-ATTACH-061 les autres champs sont ignorés")
  void otherFieldsIgnored() {
    Resp r = internal(INSPECT, "{\"extra\":1,\"keys\":[\"123\"]}");
    assertThat(objects(r).get("123").isNull()).isTrue();
  }

  private void refused(String body, String expected) {
    T4Storage.reset();
    Resp r = internal(INSPECT, body);
    String label = body.length() > 80 ? body.substring(0, 80) : body;
    assertThat(r.status()).as(label).isEqualTo(400);
    assertThat(r.text()).as(label).isEqualTo(expected);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(T4Storage.calls()).as(label).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-061 corps vide ou sans keys → 400 « Le champ \"keys\" est obligatoire. »")
  void missingKeys() {
    refused("", KEYS_REQUIRED);
    refused("{}", KEYS_REQUIRED);
    refused("{\"keys\":null}", KEYS_REQUIRED);
    refused("{\"Keys\":[\"a\"]}", KEYS_REQUIRED);
  }

  @Test
  @DisplayName("SC-ATTACH-061 corps qui n'est pas un objet JSON → 400 « JSON invalide. »")
  void invalidJson() {
    for (String body : List.of("[]", "[\"a\"]", "\"a\"", "12", "null", "{", "keys=a")) {
      refused(body, INVALID_JSON);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 keys objet, vide, de 51, en double, non chaîne, vide ou de 256 points de code → 400 « Le champ \"keys\" est invalide. »")
  void invalidKeys() {
    refused("{\"keys\":{\"0\":\"a\"}}", KEYS_INVALID);
    refused("{\"keys\":\"a\"}", KEYS_INVALID);
    refused("{\"keys\":[]}", KEYS_INVALID);
    refused(
        "{\"keys\":" + json(IntStream.range(0, 51).mapToObj(i -> "k" + i).toList()) + "}",
        KEYS_INVALID);
    refused("{\"keys\":[\"a\",\"a\"]}", KEYS_INVALID);
    refused("{\"keys\":[1]}", KEYS_INVALID);
    refused("{\"keys\":[null]}", KEYS_INVALID);
    refused("{\"keys\":[[\"a\"]]}", KEYS_INVALID);
    refused("{\"keys\":[\"\"]}", KEYS_INVALID);
    refused("{\"keys\":[\"" + "a".repeat(256) + "\"]}", KEYS_INVALID);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 erreur du stockage sur une clé → 500 pour toute la requête, jamais null")
  void storageErrorFailsTheWholeRequest() {
    T4Storage.failing("info");
    Resp r = inspect(List.of("123", T1Data.key("x.pdf")));
    assertJsonError(r, 500, INTERNAL);
  }
}

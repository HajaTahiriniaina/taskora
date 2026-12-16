package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-011 (parité de {@code RenameRule}, rejouée par HTTP sur le jeu de l'oracle PHP) et
 * SC-ATTACH-047 (DV-15 : {@code /}, {@code \} et NUL retirés avant le {@code trim}) : {@code PATCH
 * /api/attachments/{id}}.
 */
class RenameAttachmentIT extends T2WebTestBase {
  private static final AtomicInteger IDS = new AtomicInteger(9800);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private int seed(String name, int card) {
    int id = IDS.incrementAndGet();
    String key = T1Data.key("f" + id + ".pdf");
    T1Data.attachment(id, card, name, key, 6);
    T1Data.local().put(key, ascii("octets"));
    return id;
  }

  private int seed(String name) {
    return seed(name, T2Data.CARD);
  }

  private void assertRenamed(Resp r, int id, String expected) {
    assertThat(r.status()).as(r.text()).isEqualTo(200);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.json().get("name").asString()).isEqualTo(expected);
    assertThat(T2Data.row(id).get("name")).isEqualTo(expected);
    assertThat(r.text()).isEqualTo(T2Data.expectedJson(id));
  }

  static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> oracleCases() {
    return PhpOracle.results("t0-rename.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("oldName")) && !PhpOracle.isBinary(r.get("body")))
        .filter(r -> {
          String old = PhpOracle.str(r.get("oldName"));
          return !old.isEmpty()
              && old.codePointCount(0, old.length()) <= 255
              && !old.contains("\u0000");
        })
        .filter(r -> {
          JsonNode tree;
          try {
            tree = PhpOracle.JSON.readTree(PhpOracle.str(r.get("body")));
          } catch (RuntimeException e) {
            return false;
          }
          if (tree == null || !tree.isObject()) {
            return false;
          }
          JsonNode n = tree.get("name");
          return n == null || !n.isString() || !n.asString().matches("(?s).*[/\\\\\u0000].*");
        })
        .map(r ->
            org.junit.jupiter.params.provider.Arguments.of(
                PhpOracle.str(r.get("oldName")), PhpOracle.str(r.get("body")), r));
  }

  @ParameterizedTest(name = "[{index}] « {0} » ← {1}")
  @MethodSource("oracleCases")
  @DisplayName(
      "SC-ATTACH-011 — parité avec Symfony (oracle O10) : nom final ou 400 « Le champ \"name\" est obligatoire. »"
          + " identiques, troncature à 255 et extension perdue comprises")
  void sameAsSymfony(String oldName, String body, JsonNode oracle) {
    int id = seed(oldName);
    Resp r = patch(T2Data.ALICE, id, body);
    if (PhpOracle.threw(oracle)) {
      // Seul refus possible sur un corps objet ; REQUIRED porte les octets de json_encode(…, 15).
      assertThat(PhpOracle.exceptionMessage(oracle))
          .isEqualTo("Le champ \"name\" est obligatoire.");
      assertJsonError(r, 400, REQUIRED);
      assertThat(T2Data.row(id).get("name")).isEqualTo(oldName);
    } else {
      assertRenamed(r, id, PhpOracle.str(PhpOracle.value(oracle)));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-011 — Rapport final → « Rapport final.pdf » ; 300 caractères → 255 (extension perdue, parité) ;"
          + " renommage sans activité ni événement")
  void classicCases() {
    int id = seed("rapport.pdf");
    int longName = seed("rapport.pdf");
    int spaces = seed("rapport.pdf");
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    assertRenamed(patch(T2Data.ALICE, id, "{\"name\":\"Rapport final\"}"), id, "Rapport final.pdf");
    assertRenamed(
        patch(T2Data.ALICE, longName, "{\"name\":\"" + "c".repeat(300) + "\"}"),
        longName,
        "c".repeat(255));
    assertRenamed(patch(T2Data.ALICE, spaces, "{\"name\":\"  espace  \"}"), spaces, "espace.pdf");
    assertThat(T2Data.activityCount()).as("aucune activité (parité)").isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — « a/b » → « ab.pdf », « a\\b.docx » → « ab.docx », « x\\u0000y » → « xy.pdf » (DV-15)")
  void slashesAreRemoved() {
    int slash = seed("rapport.pdf");
    assertRenamed(patch(T2Data.ALICE, slash, "{\"name\":\"a/b\"}"), slash, "ab.pdf");
    int backslash = seed("rapport.pdf");
    assertRenamed(
        patch(T2Data.ALICE, backslash, "{\"name\":\"a\\\\b.docx\"}"), backslash, "ab.docx");
    int nul = seed("rapport.pdf");
    assertRenamed(patch(T2Data.ALICE, nul, "{\"name\":\"x\\u0000y\"}"), nul, "xy.pdf");
    int path = seed("rapport.pdf");
    assertRenamed(patch(T2Data.ALICE, path, "{\"name\":\"/etc/passwd\"}"), path, "etcpasswd.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — nom vide après retrait (« / », « \\ ») : 400 « Le champ \"name\" est obligatoire. », nom inchangé")
  void emptyAfterRemoval() {
    int id = seed("rapport.pdf");
    assertJsonError(patch(T2Data.ALICE, id, "{\"name\":\"/\"}"), 400, REQUIRED);
    assertJsonError(patch(T2Data.ALICE, id, "{\"name\":\" \\\\ \"}"), 400, REQUIRED);
    assertThat(T2Data.row(id).get("name")).isEqualTo("rapport.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — retrait avant le trim : « / a / » donne « a.pdf » ; 300 « / » suivis de 300 lettres : 255 lettres")
  void removalBeforeTrimAndTruncation() {
    int id = seed("rapport.pdf");
    assertRenamed(patch(T2Data.ALICE, id, "{\"name\":\" / a / \"}"), id, "a.pdf");
    assertRenamed(
        patch(T2Data.ALICE, id, "{\"name\":\"" + "/".repeat(300) + "x".repeat(300) + "\"}"),
        id,
        "x".repeat(255));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — corps vide ou {} : 400 obligatoire ; non JSON ou scalaire : 400 « JSON invalide. » ;"
          + " liste [1] : 400 obligatoire (parité)")
  void bodyShapes() {
    int id = seed("rapport.pdf");
    String token = T2Data.token(T2Data.ALICE);
    assertJsonError(
        T2Http.body(port, "PATCH", attachment(id), token, "application/json", new byte[0]),
        400,
        REQUIRED);
    assertJsonError(patch(T2Data.ALICE, id, "{}"), 400, REQUIRED);
    assertJsonError(patch(T2Data.ALICE, id, "{\"name\":null}"), 400, REQUIRED);
    assertJsonError(patch(T2Data.ALICE, id, "[1]"), 400, REQUIRED);
    for (String bad : List.of("abc", "{", "\"texte\"", "12", "true")) {
      assertJsonError(patch(T2Data.ALICE, id, bad), 400, INVALID_JSON);
    }
    assertThat(T2Data.row(id).get("name")).isEqualTo("rapport.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — AF31 résolu pour les nouveaux noms : la diffusion /uploads d'un nom renommé avec « / » ne répond plus 500")
  void deliveryOfRenamedNameWorks() {
    int id = seed("rapport.pdf");
    assertRenamed(
        patch(T2Data.ALICE, id, "{\"name\":\"dossier/secret\"}"), id, "dossiersecret.pdf");
    String key = (String) T2Data.row(id).get("storage_key");
    RawHttp.Response r = RawHttp.send(port, "GET", "/uploads/" + key);
    assertThat(r.status()).isEqualTo(200);
    RawHttp.Response d = RawHttp.send(port, "GET", "/uploads/" + key + "?download=1");
    assertThat(d.status()).isEqualTo(200);
    assertThat(new String(d.body(), StandardCharsets.US_ASCII)).isEqualTo("octets");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-011 — carte archivée : renommage normal ; Bob (admin) peut renommer la pièce d'Alice")
  void archivedAndAdmin() {
    int archived = seed("a.pdf", T2Data.CARD_ARCHIVED);
    assertRenamed(patch(T2Data.ALICE, archived, "{\"name\":\"b\"}"), archived, "b.pdf");
    int id = seed("c.pdf");
    assertRenamed(patch(T2Data.BOB, id, "{\"name\":\"d\"}"), id, "d.pdf");
  }
}

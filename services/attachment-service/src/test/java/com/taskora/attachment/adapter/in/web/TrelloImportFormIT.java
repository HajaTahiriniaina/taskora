package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImport.Part;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** SC-IMPORT-057 (critique) — formulaire interne contrôlé avant le stockage. */
@ExtendWith(OutputCaptureExtension.class)
class TrelloImportFormIT extends TrelloImportTestBase {
  private static final String MARKER = "Valeur-Sentinelle-Formulaire-7b1e";

  private static Arguments bad(String label, String field, Consumer<Copy> change) {
    return Arguments.of(label, field, change);
  }

  private static Arguments badValue(String field, String value) {
    return bad(field + " = " + value, field, c -> c.set(field, value));
  }

  static Stream<Arguments> invalidForms() {
    List<Arguments> out = new ArrayList<>();
    for (String field : List.of("boardId", "cardId", "trelloId", "name", "date", "cover", "file")) {
      out.add(bad(field + " absent", field, c -> c.remove(field)));
    }
    out.add(
        bad(
            "name en double",
            "name",
            c -> c.add(4, new Part("name", null, MARKER.getBytes(StandardCharsets.UTF_8), null))));
    out.add(
        bad(
            "partie inconnue",
            "autre",
            c -> c.add(0, new Part("autre", null, new byte[] {'1'}, null))));
    out.add(
        bad(
            "file avant un champ",
            "file",
            c -> {
              Part date = c.parts.remove(c.index("date"));
              c.parts.add(date);
            }));
    for (String field : List.of("boardId", "cardId", "uploaderId")) {
      for (String value : List.of("", "0", "-1", "abc", "1.0", "2147483648")) {
        out.add(badValue(field, value));
      }
    }
    out.add(badValue("trelloId", "0123456789ABCDEF01234567"));
    out.add(badValue("trelloId", "0123456789abcdef0123456"));
    out.add(badValue("trelloId", "0123456789abcdef012345678"));
    out.add(badValue("name", ""));
    out.add(bad("name de 256 caractères", "name", c -> c.set("name", "a".repeat(256))));
    out.add(
        bad(
            "name non UTF-8",
            "name",
            c -> c.set("name", new byte[] {'a', (byte) 0xC3, (byte) 0x28})));
    for (String value :
        List.of(
            "2026-05-04T12:34:56",
            "2026-05-04",
            "2026-13-01 10:00:00",
            "2026-02-30 10:00:00",
            "2026-05-04 24:00:00",
            "2026-05-04 12:34:56+02:00")) {
      out.add(badValue("date", value));
    }
    out.add(badValue("cover", "1"));
    out.add(badValue("cover", "TRUE"));
    out.add(badValue("cover", ""));
    return out.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidForms")
  @DisplayName("SC-IMPORT-057 formulaire invalide : 400, ni objet, ni ligne, ni fichier temporaire")
  void invalidFormRefused(
      String label, String field, Consumer<Copy> change, CapturedOutput output) {
    Copy copy = Copy.of(CARD);
    copy.file((MARKER + "-contenu").getBytes(StandardCharsets.UTF_8));
    change.accept(copy);
    State before = state();

    Wire.Answer answer = copy.send(port);

    assertThat(answer.status()).as("%s : %s", label, answer.body()).isEqualTo(400);
    String error = answer.json().get("error").asString();
    String named = "Le champ \"" + field + "\" est invalide.";
    // Une valeur hors format nomme son champ ; une structure fautive peut dire « Corps invalide. ».
    if (List.of("name", "date", "cover", "uploaderId").contains(field) && label.contains(" = ")) {
      assertThat(error).isEqualTo(named);
    } else {
      assertThat(error).isIn(named, "Corps invalide.");
    }
    assertThat(state()).isEqualTo(before);
    assertThat(TrelloImport.temporaryFilesContaining(MARKER)).isEmpty();
    assertThat(output.getAll()).doesNotContain(MARKER);
  }

  static Stream<Arguments> wrongReferences() {
    return Stream.of(
        Arguments.of(
            "carte d'un autre tableau", 9501, T2Data.CARD_EVE, String.valueOf(T2Data.ALICE)),
        Arguments.of("carte inexistante", 9501, 999_999, String.valueOf(T2Data.ALICE)),
        Arguments.of("tableau sans la carte", 9510, T2Data.CARD, String.valueOf(T2Data.ALICE)),
        Arguments.of("auteur inconnu", 9501, T2Data.CARD, "999999"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("wrongReferences")
  @DisplayName("SC-IMPORT-057 carte d'un autre tableau ou auteur inconnu : 400, rien d'écrit")
  void wrongReferenceRefused(String label, int board, int card, String uploader) {
    Copy copy = Copy.of(TrelloImport.nextFileId(), board, card);
    copy.set("uploaderId", uploader);
    State before = state();

    Wire.Answer answer = copy.send(port);

    assertThat(answer.status()).as("%s : %s", label, answer.body()).isEqualTo(400);
    assertThat(answer.json().get("error").asString()).isNotBlank();
    assertThat(state()).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "trello-file-0",
        "trello-file-01",
        "trello-file-x",
        "trello-file-12345678901",
        "trello-file-9999999999",
        "autre-1"
      })
  @DisplayName("SC-IMPORT-057 clé d'idempotence invalide : 400 sans attendre le corps")
  void invalidIdempotencyKey(String key) {
    Copy copy = Copy.of(CARD);
    copy.headers.put("Idempotency-Key", key);
    if (key.isEmpty()) {
      copy.headers.remove("Idempotency-Key");
    }
    refusedWithoutBody(copy);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "9501/9501", "9501/9501/xyz", "0/9501/0123456789abcdef01234567"})
  @DisplayName("SC-IMPORT-057 X-Import-Target absent ou mal formé : 400")
  void invalidTarget(String target) {
    Copy copy = Copy.of(CARD);
    if (target.isEmpty()) {
      copy.headers.remove("X-Import-Target");
    } else {
      copy.headers.put("X-Import-Target", target);
    }
    State before = state();
    assertThat(copy.send(port).status()).isEqualTo(400);
    assertThat(state()).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(strings = {"boardId", "cardId", "trelloId"})
  @DisplayName("SC-IMPORT-057 X-Import-Target différent des champs : 400, rien d'écrit")
  void targetMustEqualFields(String field) {
    Copy copy = Copy.of(CARD);
    copy.set(field, "trelloId".equals(field) ? "f".repeat(24) : "9502");
    State before = state();
    assertThat(copy.send(port).status()).isEqualTo(400);
    assertThat(state()).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(strings = {"application/json", "multipart/form-data", "text/plain"})
  @DisplayName("SC-IMPORT-057 corps qui n'est pas un formulaire : 400")
  void notMultipart(String contentType) {
    Copy copy = Copy.of(CARD);
    copy.headers.put("Content-Type", contentType);
    State before = state();
    assertThat(copy.send(port).status()).isEqualTo(400);
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-057 corps coupé au milieu du fichier : rien d'écrit, rien ne reste")
  void truncatedBody() {
    Copy copy = Copy.of(CARD);
    copy.file((MARKER + "x".repeat(20_000)).getBytes(StandardCharsets.UTF_8));
    State before = state();
    try (Wire wire = copy.open(port, copy.length())) {
      wire.send(copy.prefix(copy.index("file")));
      wire.send(copy.parts.get(copy.index("file")).head());
      wire.send(MARKER.getBytes(StandardCharsets.UTF_8));
    }
    // Le service voit la coupure : une copie valide reste possible aussitôt après.
    copy(Copy.of(CARD));
    assertThat(T2Data.attachmentCount()).isEqualTo(before.attachments() + 1);
    assertThat(TrelloImport.temporaryFilesContaining(MARKER)).isEmpty();
  }

  private void refusedWithoutBody(Copy copy) {
    State before = state();
    try (Wire wire = copy.open(port, copy.length())) {
      Wire.Answer answer = wire.answer(Duration.ofSeconds(10));
      assertThat(answer.status()).as(answer.body()).isEqualTo(400);
      assertThat(answer.json().get("error").asString()).isNotBlank();
    }
    assertThat(state()).isEqualTo(before);
  }
}

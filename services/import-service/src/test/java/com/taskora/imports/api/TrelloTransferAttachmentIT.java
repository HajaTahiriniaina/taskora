package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpResponse;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-062 (critique) — pannes d'attachment-service (tableau du §3.2). */
@ExtendWith(OutputCaptureExtension.class)
class TrelloTransferAttachmentIT extends TransferTestBase {
  private static final String STORAGE = "Copie impossible (stockage)";
  private static final String MARKER = "T2MARK-PANNE-ATTACHMENT";

  static Stream<Arguments> definitive() {
    return Stream.of(
        Arguments.of("400", Reply.of(400)),
        Arguments.of("413", Reply.of(413)),
        Arguments.of("500", Reply.of(500)),
        Arguments.of("409", Reply.of(409)),
        Arguments.of("404", Reply.of(404)),
        Arguments.of("204", Reply.of(204, "")),
        Arguments.of("302", Reply.of(302, "{}")),
        Arguments.of("201 illisible", Reply.of(201, "pas du JSON")),
        Arguments.of("201 sans identifiant", Reply.of(201, "{}")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("definitive")
  @DisplayName("SC-IMPORT-062 refus définitif : « Copie impossible (stockage) », la suite continue")
  void definitiveFailure(String label, Reply reply) {
    long first = file(1);
    long second = file(2);
    trello(ok(MARKER));
    ATTACHMENT.script(reply);

    JsonNode pass = pass();

    assertThat(pass.get("errors"))
        .isEqualTo(tree("[{\"name\":\"f1.bin\",\"error\":\"" + STORAGE + "\"}]"));
    assertRow(first, "failed", STORAGE);
    assertRow(second, "done", null);
    assertThat(claims()).isZero();
    assertThat(temporaryFiles(MARKER, 1)).isEmpty();
  }

  static Stream<Arguments> transientFailures() {
    return Stream.of(
        Arguments.of("503", Reply.of(503)),
        Arguments.of("coupure", Reply.cut()),
        Arguments.of("réponse tronquée", Reply.truncated()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("transientFailures")
  @DisplayName("SC-IMPORT-062 panne passagère : ligne en attente, fin de passe, retryAfter 10")
  void transientFailure(String label, Reply reply) {
    long first = file(1);
    long second = file(2);
    trello(ok(MARKER));
    ATTACHMENT.script(reply);

    JsonNode pass = pass();

    assertThat(retryAfter(pass)).isEqualTo(10);
    assertThat(pass.get("errors")).isEmpty();
    assertRow(first, "pending", null);
    assertRow(second, "pending", null);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(claims()).isZero();
    assertThat(temporaryFiles(MARKER, 1)).isEmpty();
  }

  @Test
  @DisplayName("SC-IMPORT-062 connexion refusée : ligne en attente, retryAfter 10")
  void connectionRefused() {
    long id = file(1);
    trello(ok(MARKER));
    ATTACHMENT.refuseConnections();

    JsonNode pass = pass();

    assertThat(retryAfter(pass)).isEqualTo(10);
    assertRow(id, "pending", null);
    assertThat(claims()).isZero();
    assertThat(temporaryFiles(MARKER, 1)).isEmpty();
  }

  @Test
  @DisplayName("SC-IMPORT-062 secret refusé : 500, un seul ERROR sans valeur, file intacte")
  void secretRefused(CapturedOutput output) {
    long first = file(1);
    long second = file(2);
    trello(ok(MARKER));
    ATTACHMENT.script(Reply.of(401));
    int before = output.getAll().length();

    HttpResponse<String> r = transfer(BOARD_ID);

    assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
    assertThat(tree(r.body())).isEqualTo(tree("{\"error\":\"Erreur interne du serveur.\"}"));
    String logs = output.getAll().substring(before);
    assertThat(logs.lines().filter(l -> l.contains(" ERROR "))).hasSize(1);
    assertThat(logs).doesNotContain(Sentinels.SECRET_TO_ATTACHMENT, KEY, TOKEN);
    assertRow(first, "pending", null);
    assertRow(second, "pending", null);
    assertThat(claims()).isZero();
    assertThat(temporaryFiles(MARKER, 1)).isEmpty();
  }
}

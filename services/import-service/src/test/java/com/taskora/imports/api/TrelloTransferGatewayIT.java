package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-062, décision du 27/12 : passerelle interne (502, 504) et écoute absente (404). */
@ExtendWith(OutputCaptureExtension.class)
class TrelloTransferGatewayIT extends TransferTestBase {
  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {502, 504})
  @DisplayName("SC-IMPORT-062 502 et 504 : ligne en attente, fin de passe, retryAfter 10")
  void gatewayFailure(int status) {
    long first = file(1);
    long second = file(2);
    trello(ok("contenu"));
    ATTACHMENT.script(Reply.of(status, "<html>Bad gateway</html>"));

    JsonNode pass = pass();

    assertThat(retryAfter(pass)).isEqualTo(10);
    assertThat(pass.get("errors")).isEmpty();
    assertRow(first, "pending", null);
    assertRow(second, "pending", null);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-062 404 : comme un secret refusé, 500, un seul ERROR, file intacte")
  void listenerNotDeployed(CapturedOutput output) {
    long first = file(1);
    long second = file(2);
    trello(ok("contenu"));
    ATTACHMENT.script(Reply.of(404, "<html>Not Found</html>"));
    int before = output.getAll().length();

    HttpResponse<String> r = transfer(BOARD_ID);

    assertRow(first, "pending", null);
    assertRow(second, "pending", null);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
    assertThat(tree(r.body())).isEqualTo(tree("{\"error\":\"Erreur interne du serveur.\"}"));
    String logs = output.getAll().substring(before);
    assertThat(logs.lines().filter(l -> l.contains(" ERROR "))).hasSize(1);
    assertThat(logs).doesNotContain(Sentinels.SECRET_TO_ATTACHMENT, KEY, TOKEN);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(claims()).isZero();
  }
}

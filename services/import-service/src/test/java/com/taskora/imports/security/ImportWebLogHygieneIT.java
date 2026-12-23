package com.taskora.imports.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TrelloSimulator;
import com.taskora.imports.support.TrelloTestCredentials;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** SC-IMPORT-008 — rien de secret ni de saisi par l'utilisateur dans les journaux des routes. */
@ExtendWith(OutputCaptureExtension.class)
class ImportWebLogHygieneIT extends ImportWebTestBase {

  @Test
  @DisplayName(
      "SC-IMPORT-008 — clé, jeton Trello, jeton Taskora, secret, titre et nom de fichier absents des journaux")
  void nothingLeaks(CapturedOutput output) {
    String title = "titre-sentinelle-" + Sentinels.hex(8);
    String fileName = "fichier-sentinelle-" + Sentinels.hex(8) + ".json";
    String member = "membre-sentinelle-" + Sentinels.hex(8);
    String jwt = token();
    String body =
        "{\"key\":\""
            + TrelloTestCredentials.KEY
            + "\",\"token\":\""
            + TrelloTestCredentials.TOKEN
            + "\"}";
    for (int status : new int[] {200, 401, 500}) {
      TrelloSimulator.reset();
      TrelloSimulator.SERVER.stubFor(
          get(urlPathEqualTo("/1/members/me"))
              .willReturn(aResponse().withStatus(status).withBody("{}")));
      assertThat(check(jwt, body).statusCode())
          .isEqualTo(status == 200 ? 200 : status == 401 ? 422 : 502);
    }
    Map<String, Object> export = Exports.oneCard();
    export.put("name", title);
    array(export, "members").add(obj("id", "m1", "fullName", member));
    byte[] content = Exports.bytes(export);
    assertThat(import_(jwt, fileName, content).statusCode()).isEqualTo(201);
    BOARD.script(Reply.error(500));
    assertThat(import_(jwt, fileName, content).statusCode()).isEqualTo(500);
    byte[] invalid = ("{\"name\":\"" + title + "\"").getBytes(StandardCharsets.UTF_8);
    assertThat(import_(jwt, fileName, invalid).statusCode()).isEqualTo(400);
    String rejected = jwt.substring(0, jwt.length() - 4) + "AAAA";
    assertThat(import_(rejected, fileName, content).statusCode()).isEqualTo(401);
    assertThat(output.getAll())
        .doesNotContain(TrelloTestCredentials.KEY)
        .doesNotContain(TrelloTestCredentials.TOKEN)
        .doesNotContain(jwt.substring(jwt.lastIndexOf('.') + 1, jwt.length() - 4))
        .doesNotContain(Sentinels.SECRET_TO_BOARD)
        .doesNotContain(title)
        .doesNotContain(fileName)
        .doesNotContain(member)
        .doesNotContain(ALICE);
  }

  private HttpResponse<String> import_(String jwt, String fileName, byte[] content) {
    return send(upload(jwt, multipart("file", fileName, content)));
  }
}

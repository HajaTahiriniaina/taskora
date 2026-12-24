package com.taskora.imports.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-012 et SC-IMPORT-026 (critiques) — par la route : URL et redirections hostiles. */
class TrelloTransferSsrfIT extends TransferTestBase {
  private static final String NETWORK = "Téléchargement impossible (réseau)";
  private static final String PATH =
      "/1/cards/aaaaaaaaaaaaaaaaaaaaaaaa/attachments/bbbbbbbbbbbbbbbbbbbbbbbb/download/f";

  private void assertNeverOutside() {
    assertThat(TrelloSimulator.tripwireConnections()).isZero();
    assertThat(TrelloSimulator.RESOLVED).isSubsetOf(TrelloSimulator.TRELLO, TrelloSimulator.API);
    for (var event : TrelloSimulator.SERVER.getAllServeEvents()) {
      LoggedRequest r = event.getRequest();
      if (r.containsHeader("Authorization")) {
        assertThat(r.getHeader("Host")).isIn("trello.com", "api.trello.com");
      }
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://trello.com" + PATH,
        "https://exemple.test" + PATH,
        "https://trello.com.exemple.test" + PATH,
        "https://trello.com@exemple.test" + PATH,
        "https://exemple.test/?u=https://trello.com" + PATH,
        "https://trello.com:8443" + PATH,
        "https://127.0.0.1" + PATH,
        "https://[::1]" + PATH,
        "https://169.254.169.254/latest/meta-data/",
        "https://trello.com/1/members/me",
        "file:///etc/passwd",
        "https://trello.com" + PATH + "\n",
        ""
      })
  @DisplayName("SC-IMPORT-012 URL hostile dans la file : échec réseau sans aucune connexion")
  void hostileUrl(String url) {
    long id = file(BOARD_ID, CARD, 1, "hostile.bin", url);
    trello(ok("jamais"));

    assertThat(pass().get("errors"))
        .isEqualTo(tree("[{\"name\":\"hostile.bin\",\"error\":\"" + NETWORK + "\"}]"));

    assertRow(id, "failed", NETWORK);
    assertThat(downloads()).isZero();
    assertThat(ATTACHMENT.connections()).isZero();
    assertNeverOutside();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://exemple.test/vol",
        "https://trello.com.exemple.test/vol",
        "http://trello.com/vol",
        "https://trello.com:8443/vol",
        "https://u@trello.com/vol",
        "https://127.0.0.1/vol",
        "//exemple.test/vol"
      })
  @DisplayName("SC-IMPORT-026 redirection hors liste blanche : refus sans connexion (ID2)")
  void hostileRedirect(String location) {
    long id = file(1);
    trello(aResponse().withStatus(302).withHeader("Location", location));

    pass();

    assertRow(id, "failed", NETWORK);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ATTACHMENT.connections()).isZero();
    assertNeverOutside();
  }

  private long chain(int hops) {
    long id = file(1);
    trello(1, aResponse().withStatus(302).withHeader("Location", hop(1)));
    for (int i = 1; i <= hops; i++) {
      TrelloSimulator.SERVER.stubFor(
          com.github.tomakehurst.wiremock.client.WireMock.get("/saut/" + i)
              .willReturn(
                  i == hops
                      ? ok("contenu")
                      : aResponse().withStatus(302).withHeader("Location", hop(i + 1))));
    }
    return id;
  }

  private static String hop(int i) {
    return "https://api.trello.com/saut/" + i;
  }

  @ParameterizedTest
  @ValueSource(ints = {3, 4})
  @DisplayName("SC-IMPORT-053 trois redirections suivies, une quatrième refusée")
  void redirectBound(int hops) {
    long id = chain(hops);

    pass();

    if (hops == 3) {
      assertRow(id, "done", null);
      assertThat(downloads()).isEqualTo(4);
      List<String> authorizations =
          TrelloSimulator.SERVER.getAllServeEvents().stream()
              .map(e -> e.getRequest().getHeader("Authorization"))
              .toList();
      assertThat(authorizations)
          .containsOnly("OAuth oauth_consumer_key=\"" + KEY + "\", oauth_token=\"" + TOKEN + "\"");
    } else {
      assertRow(id, "failed", NETWORK);
      assertThat(downloads()).isEqualTo(4);
    }
    assertNeverOutside();
  }
}

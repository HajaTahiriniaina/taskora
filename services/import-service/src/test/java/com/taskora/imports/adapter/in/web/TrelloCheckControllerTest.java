package com.taskora.imports.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.application.service.CheckTrelloCredentialsService;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.support.TrelloTestCredentials;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * SC-IMPORT-007 (important), SC-IMPORT-032 (EI7) — {@code POST /api/import/trello/check} : statuts
 * et messages exacts (400, 422 jamais 401, 502), client Trello doublé. IF16.
 */
class TrelloCheckControllerTest {
  private static final String MALFORMED =
      "Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.";
  private static final String REJECTED =
      "Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.";
  private static final String VALID =
      "{\"key\":\""
          + TrelloTestCredentials.KEY
          + "\",\"token\":\""
          + TrelloTestCredentials.TOKEN
          + "\"}";

  private TrelloClientPort client;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    client = mock(TrelloClientPort.class);
    mvc =
        MockMvcBuilders.standaloneSetup(
                new TrelloCheckController(new CheckTrelloCredentialsService(client)))
            .setControllerAdvice(new ApiErrorHandler())
            .build();
  }

  private org.springframework.test.web.servlet.ResultActions check(String body) throws Exception {
    return mvc.perform(
        post("/api/import/trello/check").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  @DisplayName("SC-IMPORT-007 compte vérifié : 200 {fullName, username}")
  void ok() throws Exception {
    when(client.check(any()))
        .thenReturn(new TrelloResult.Checked(new TrelloAccount("Ada Lovelace", "ada")));
    check(VALID)
        .andExpect(status().isOk())
        .andExpect(content().json("{\"fullName\":\"Ada Lovelace\",\"username\":\"ada\"}", true));
  }

  @Test
  @DisplayName("SC-IMPORT-007 clé et jeton passés au client après trim((string) …)")
  void trimmed() throws Exception {
    when(client.check(any())).thenReturn(new TrelloResult.Checked(new TrelloAccount("", "")));
    check(
            "{\"key\":\"  "
                + TrelloTestCredentials.KEY
                + "\\n\",\"token\":\" "
                + TrelloTestCredentials.TOKEN
                + " \"}")
        .andExpect(status().isOk())
        .andExpect(content().json("{\"fullName\":\"\",\"username\":\"\"}", true));
    ArgumentCaptor<TrelloCredentials> captor = ArgumentCaptor.forClass(TrelloCredentials.class);
    verify(client).check(captor.capture());
    assertThat(captor.getValue().key()).isEqualTo(TrelloTestCredentials.KEY);
    assertThat(captor.getValue().token()).isEqualTo(TrelloTestCredentials.TOKEN);
  }

  static Stream<Arguments> malformed() {
    return Stream.of(
        Arguments.of(
            "clé trop courte",
            "{\"key\":\"abc\",\"token\":\"" + TrelloTestCredentials.TOKEN + "\"}"),
        Arguments.of(
            "jeton trop court", "{\"key\":\"" + TrelloTestCredentials.KEY + "\",\"token\":\"x\"}"),
        Arguments.of(
            "clé en majuscules",
            "{\"key\":\""
                + TrelloTestCredentials.KEY.toUpperCase()
                + "\",\"token\":\""
                + TrelloTestCredentials.TOKEN
                + "\"}"),
        Arguments.of("champs absents", "{}"),
        Arguments.of("corps vide", ""),
        Arguments.of("valeurs non textuelles", "{\"key\":123,\"token\":true}"),
        Arguments.of("tableau JSON", "[1]"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("malformed")
  @DisplayName("SC-IMPORT-007 identifiants mal formés : 400, message exact, Trello jamais appelé")
  void malformedCredentials(String label, String body) throws Exception {
    check(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(MALFORMED));
    verifyNoInteractions(client);
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"pas du json", "\"abc\"", "12"})
  @DisplayName("SC-IMPORT-007 corps qui n'est pas un objet JSON : 400 « JSON invalide. »")
  void invalidBody(String body) throws Exception {
    check(body)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("JSON invalide."));
    verifyNoInteractions(client);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-007 jeton refusé par Trello : 422 (jamais 401, le front déconnecterait l'utilisateur)")
  void tokenRejected() throws Exception {
    when(client.check(any())).thenReturn(new TrelloResult.TokenRejected());
    check(VALID)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value(REJECTED));
  }

  static Stream<Arguments> unavailable() {
    return Stream.of(
        Arguments.of(
            "HTTP 500",
            new TrelloResult.Refused(500),
            "Trello ne répond pas correctement (HTTP 500). Réessayez plus tard."),
        Arguments.of(
            "HTTP 403",
            new TrelloResult.Refused(403),
            "Trello ne répond pas correctement (HTTP 403). Réessayez plus tard."),
        Arguments.of(
            "HTTP 404",
            new TrelloResult.NotFound(),
            "Trello ne répond pas correctement (HTTP 404). Réessayez plus tard."),
        Arguments.of(
            "HTTP 429",
            new TrelloResult.RateLimited(30),
            "Trello ne répond pas correctement (HTTP 429). Réessayez plus tard."),
        Arguments.of(
            "EI7 panne réseau",
            new TrelloResult.NetworkError(),
            "Trello ne répond pas correctement. Réessayez plus tard."),
        Arguments.of(
            "EI7 délai",
            new TrelloResult.Timeout(),
            "Trello ne répond pas correctement. Réessayez plus tard."));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unavailable")
  @DisplayName(
      "SC-IMPORT-007 Trello en panne ou hors délai : 502 et message exact (EI7 : plus de 500)")
  void badGateway(String label, TrelloResult result, String message) throws Exception {
    when(client.check(any())).thenReturn(result);
    check(VALID).andExpect(status().isBadGateway()).andExpect(jsonPath("$.error").value(message));
  }
}

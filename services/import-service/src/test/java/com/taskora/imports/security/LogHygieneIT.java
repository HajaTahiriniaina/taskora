package com.taskora.imports.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.taskora.imports.support.ImportContextTestBase;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TrelloSimulator;
import com.taskora.imports.support.TrelloTestCredentials;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-IMPORT-031 (critique, SC-IMPORT-008) — la clé et le jeton Trello synthétiques ({@link
 * TrelloTestCredentials}) n'apparaissent ni dans les journaux capturés du service réel, ni dans les
 * exceptions, ni dans les résultats, ni dans {@code toString()}, après {@code check}, un
 * téléchargement réussi, un 401, un 429, une erreur réseau et une exception interne.
 */
@Import(TrelloSimulator.Beans.class)
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneIT extends ImportContextTestBase {
  private static final String CARD = "5f0b9c1a2d3e4f5061728394";
  private static final String ATTACHMENT = "5f0b9c1a2d3e4f5061728395";
  private static final String PATH =
      "/1/cards/" + CARD + "/attachments/" + ATTACHMENT + "/download/f.bin";
  private static final String URL = "https://trello.com" + PATH;
  private static final TrelloCredentials CREDENTIALS =
      new TrelloCredentials(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);

  @Autowired TrelloClientPort client;
  @Autowired CheckTrelloCredentialsUseCase check;

  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  @BeforeEach
  void reset() {
    TrelloSimulator.reset();
  }

  private static OutputStream discard() {
    return OutputStream.nullOutputStream();
  }

  private static void assertNoSecret(String where, String text) {
    assertThat(text)
        .as(where)
        .doesNotContain(TrelloTestCredentials.KEY)
        .doesNotContain(TrelloTestCredentials.TOKEN);
    for (String secret : Sentinels.secrets()) {
      assertThat(text).as(where).doesNotContain(secret);
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-031 check, téléchargement, 401, 429, réseau, exception interne : 0 occurrence")
  void noOccurrenceAnywhere(CapturedOutput output) {
    List<Object> observed = new ArrayList<>();

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody("{\"fullName\":\"Ada\",\"username\":\"ada\"}")));
    observed.add(client.check(CREDENTIALS));
    observed.add(check.check(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN));

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("contenu")));
    observed.add(client.download(CREDENTIALS, URL, discard(), Duration.ofSeconds(20)));

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(401)));
    observed.add(client.download(CREDENTIALS, URL, discard(), Duration.ofSeconds(20)));
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me")).willReturn(aResponse().withStatus(401)));
    try {
      check.check(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);
    } catch (RuntimeException e) {
      observed.add(e);
      observed.add(String.valueOf(e.getMessage()));
      observed.add(stack(e));
    }

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "30")));
    observed.add(client.download(CREDENTIALS, URL, discard(), Duration.ofSeconds(20)));

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    observed.add(client.download(CREDENTIALS, URL, discard(), Duration.ofSeconds(20)));
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo("/1/members/me"))
            .willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
    try {
      check.check(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);
    } catch (RuntimeException e) {
      observed.add(stack(e));
    }

    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("contenu")));
    OutputStream failing =
        new OutputStream() {
          @Override
          public void write(int b) throws IOException {
            throw new IOException("disque plein");
          }
        };
    try {
      observed.add(client.download(CREDENTIALS, URL, failing, Duration.ofSeconds(20)));
    } catch (RuntimeException e) {
      observed.add(stack(e));
    }

    for (Object o : observed) {
      assertNoSecret("résultat ou exception : " + o.getClass().getSimpleName(), String.valueOf(o));
      if (o instanceof TrelloResult r) {
        assertNoSecret("toString " + r.getClass().getSimpleName(), r.toString());
      }
    }
    assertNoSecret("journaux capturés", output.getAll());
  }

  private static String stack(Throwable t) {
    StringBuilder sb = new StringBuilder();
    for (Throwable c = t; c != null; c = c.getCause()) {
      sb.append(c).append('\n');
      for (StackTraceElement e : c.getStackTrace()) {
        sb.append(e).append('\n');
      }
    }
    return sb.toString();
  }
}

package com.taskora.board.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;

/**
 * Symfony simulé pour {@code POST /internal/attachments/{id}/thumbnail} (symfony.internal.yaml,
 * SC-CARD-037), sur le même serveur WireMock que les notifications ({@link SymfonyStub}). Sans
 * stub, WireMock répond 404 : board-service doit alors se replier sur l'original. {@link
 * SymfonyStub#reset()} (début de chaque test) efface les stubs et le journal.
 */
public final class LotBThumbnailStub {
  private LotBThumbnailStub() {}

  public static String path(int attachmentId) {
    return "/internal/attachments/" + attachmentId + "/thumbnail";
  }

  /** Réponse {@code 200 {"thumbKey": …}} après un délai (0 = immédiate). */
  public static void answerKey(int attachmentId, String thumbKey, int delayMillis) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(path(attachmentId)))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"thumbKey\":\"" + thumbKey + "\"}")
                        .withFixedDelay(delayMillis)));
  }

  /** Réponse {@code 200 {"thumbKey": null}} (non image ou échec de génération côté Symfony). */
  public static void answerNull(int attachmentId) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(path(attachmentId)))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"thumbKey\":null}")));
  }

  /** Réponse d'erreur (500, 401, 404…) après un délai. */
  public static void answerStatus(int attachmentId, int status, int delayMillis) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(path(attachmentId)))
                .willReturn(
                    aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"x\"}")
                        .withFixedDelay(delayMillis)));
  }

  /** Réponse quelconque (corps non conforme au contrat, par exemple). */
  public static void answerRaw(int attachmentId, int status, String contentType, String rawBody) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(path(attachmentId)))
                .willReturn(
                    aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", contentType)
                        .withBody(rawBody)));
  }

  /** Symfony injoignable : connexion coupée, réponse vide ou corps tronqué. */
  public static void fault(int attachmentId, Fault fault) {
    SymfonyStub.server()
        .stubFor(post(urlEqualTo(path(attachmentId))).willReturn(aResponse().withFault(fault)));
  }

  /** Tous les appels de miniature reçus. */
  public static List<LoggedRequest> calls() {
    return SymfonyStub.server()
        .findAll(postRequestedFor(urlPathMatching("/internal/attachments/[^/]+/thumbnail")));
  }

  /** Appels reçus pour une pièce jointe. */
  public static List<LoggedRequest> calls(int attachmentId) {
    return SymfonyStub.server().findAll(postRequestedFor(urlEqualTo(path(attachmentId))));
  }
}

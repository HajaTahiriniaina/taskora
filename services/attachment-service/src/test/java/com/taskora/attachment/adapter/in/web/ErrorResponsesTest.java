package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.exception.InTrashException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.exception.TokenRejection;
import jakarta.servlet.RequestDispatcher;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * SC-ATTACH-041 — formats d'erreur de {@code /api}, {@code /uploads} et {@code /error} : statut et
 * corps du contrat, aucun détail ni clé dans la réponse ou le journal.
 */
@ExtendWith(OutputCaptureExtension.class)
class ErrorResponsesTest {
  private static final String DETAIL = "2026/12/cle-sentinelle/Nom-Sentinelle.pdf";

  private final ApiErrorAdvice api = new ApiErrorAdvice();
  private final UploadErrorAdvice uploads = new UploadErrorAdvice();
  private final ErrorEndpointController endpoint = new ErrorEndpointController();
  private final MockHttpServletResponse response = new MockHttpServletResponse();

  private static StorageUnavailableException storageDown() {
    return new StorageUnavailableException("read", 1, "AccessDenied", new IOException(DETAIL));
  }

  private String body() throws UnsupportedEncodingException {
    return response.getContentAsString();
  }

  private static String utf8(byte[] bytes) {
    return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
  }

  private void assertJson(int status, String message) {
    assertThat(response.getStatus()).isEqualTo(status);
    assertThat(response.getContentType()).isEqualTo("application/json");
    assertThat(response.getHeader("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(response.getContentAsByteArray()).isEqualTo(WebErrors.jsonBody(message));
  }

  private void assertPage(int status) {
    assertThat(response.getStatus()).isEqualTo(status);
    assertThat(response.getContentType()).startsWith("text/html");
    assertThat(response.getContentAsByteArray()).isEqualTo(WebErrors.page(status));
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /api, refus métier : 404 avec le message du contrat")
  void apiDomainError() throws IOException {
    api.domain(new ResourceNotFoundException(), response);
    assertJson(404, "Ressource introuvable.");
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /api, corbeille : 404 avec le message propre à la corbeille")
  void apiTrashError() throws IOException {
    api.domain(new InTrashException(InTrashException.BOARD), response);
    assertJson(404, InTrashException.BOARD);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /api, jeton refusé : 401 Lexik avec WWW-Authenticate")
  void apiTokenError() throws IOException {
    api.domain(new TokenRejectedException(TokenRejection.EXPIRED), response);
    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(utf8(response.getContentAsByteArray()))
        .isEqualTo("{\"code\":401,\"message\":\"Expired JWT Token\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — /api, stockage indisponible : 500 générique ; journal avec opération et code"
          + " seulement")
  void apiStorageError(CapturedOutput output) throws IOException {
    api.storage(storageDown(), response);
    assertJson(500, "Erreur interne du serveur.");
    assertThat(output.getAll())
        .contains("operation=read keyCount=1 errorCode=AccessDenied")
        .doesNotContain(DETAIL);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /api, erreur inattendue : 500 sans détail, classe seule au journal")
  void apiInternalError(CapturedOutput output) throws IOException {
    api.internal(new IllegalStateException(DETAIL), response);
    assertJson(500, "Erreur interne du serveur.");
    assertThat(output.getAll())
        .contains("unhandled error class=java.lang.IllegalStateException")
        .doesNotContain(DETAIL);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /api, réponse déjà validée : ni statut ni corps modifiés")
  void apiCommitted() throws IOException {
    response.setStatus(200);
    response.flushBuffer();
    api.domain(new ResourceNotFoundException(), response);
    api.storage(storageDown(), response);
    api.internal(new IllegalStateException(), response);
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(body()).isEmpty();
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @CsvSource({"GET", "HEAD"})
  @DisplayName(
      "SC-ATTACH-041 — /uploads, stockage indisponible : page 500 (HEAD sans corps), journal sans"
          + " clé")
  void uploadStorageError(String method, CapturedOutput output) throws IOException {
    uploads.storage(storageDown(), new MockHttpServletRequest(method, "/uploads/x"), response);
    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(response.getContentLength()).isEqualTo(WebErrors.page(500).length);
    assertThat(response.getContentAsByteArray())
        .isEqualTo("HEAD".equals(method) ? new byte[0] : WebErrors.page(500));
    assertThat(output.getAll())
        .contains("operation=read keyCount=1 errorCode=AccessDenied")
        .doesNotContain(DETAIL);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /uploads, erreur inattendue : page 500 sans détail")
  void uploadInternalError(CapturedOutput output) throws IOException {
    uploads.internal(
        new IllegalStateException(DETAIL),
        new MockHttpServletRequest("GET", "/uploads/x"),
        response);
    assertPage(500);
    assertThat(output.getAll())
        .contains("unhandled error class=java.lang.IllegalStateException")
        .doesNotContain(DETAIL);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /uploads, réponse déjà validée : rien n'est ajouté")
  void uploadCommitted() throws IOException {
    response.setStatus(206);
    response.flushBuffer();
    uploads.internal(
        new IllegalStateException(), new MockHttpServletRequest("GET", "/uploads/x"), response);
    assertThat(response.getStatus()).isEqualTo(206);
    assertThat(body()).isEmpty();
  }

  @FunctionalInterface
  interface Handler {
    void handle(
        ErrorEndpointController controller,
        MockHttpServletRequest request,
        MockHttpServletResponse response)
        throws IOException;
  }

  static Stream<Arguments> handlers() {
    return Stream.of(
        Arguments.of("GET", (Handler) ErrorEndpointController::errorGet),
        Arguments.of("POST", (Handler) ErrorEndpointController::errorPost),
        Arguments.of("PUT", (Handler) ErrorEndpointController::errorPut),
        Arguments.of("PATCH", (Handler) ErrorEndpointController::errorPatch),
        Arguments.of("DELETE", (Handler) ErrorEndpointController::errorDelete),
        Arguments.of("OPTIONS", (Handler) ErrorEndpointController::errorOther));
  }

  private static MockHttpServletRequest errorRequest(String method, String uri, Object status) {
    MockHttpServletRequest request = new MockHttpServletRequest(method, "/error");
    request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, uri);
    request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
    return request;
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("handlers")
  @DisplayName(
      "SC-ATTACH-041 — /error, toutes méthodes : la zone de l'URI d'origine décide du format, un"
          + " 4xx devient 404")
  void errorEndpoint(String method, Handler handler) throws IOException {
    handler.handle(endpoint, errorRequest(method, "/api/attachments/1/content", 405), response);
    assertJson(404, "Ressource introuvable.");
    MockHttpServletResponse page = new MockHttpServletResponse();
    handler.handle(endpoint, errorRequest(method, "/uploads/a", 503), page);
    assertThat(page.getStatus()).isEqualTo(500);
    assertThat(page.getContentAsByteArray()).isEqualTo(WebErrors.page(500));
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /error atteint directement, sans attributs : 404 JSON")
  void errorWithoutAttributes() throws IOException {
    endpoint.errorGet(new MockHttpServletRequest("GET", "/error"), response);
    assertJson(404, "Ressource introuvable.");
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /error d'une requête HEAD sur /uploads : page 404 sans corps")
  void errorHead() throws IOException {
    endpoint.errorOther(errorRequest("HEAD", "/uploads/a", 400), response);
    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getContentLength()).isEqualTo(WebErrors.page(404).length);
    assertThat(response.getContentAsByteArray()).isEmpty();
  }
}

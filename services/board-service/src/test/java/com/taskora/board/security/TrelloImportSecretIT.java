package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import com.taskora.board.support.ImportSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-048 — un secret par appelant, sous forme normale et encodée. */
class TrelloImportSecretIT extends ImportApiTestBase {
  private static final String DENIED = "{\"error\":\"Accès interne refusé.\"}";
  private static final String CLAIM =
      "{\"eventId\":\"3f2c1a7e-9b4d-4e6f-8a1c-2d5e7f9a0b1c\",\"userId\":2,"
          + "\"email\":\"elodie@exemple.test\"}";
  private static final List<String> IMPORT_PATHS =
      List.of(PATH, "/%69nternal/imports/trello", "/internal/imports/%74rello");
  private static final List<String> CLAIM_PATHS =
      List.of("/internal/invitations/claim", "/%69nternal/invitations/claim");

  private static String command() {
    return new String(ImportCommands.bytes(ImportCommands.small()), StandardCharsets.UTF_8);
  }

  static Stream<Arguments> refusedOnImport() {
    List<Arguments> out = new ArrayList<>();
    for (String path : IMPORT_PATHS) {
      out.add(Arguments.of(path, "absent", null));
      out.add(Arguments.of(path, "vide", ""));
      out.add(Arguments.of(path, "identity", IDENTITY_TO_BOARD_SECRET));
      out.add(Arguments.of(path, "board-to-symfony", BOARD_TO_SYMFONY_SECRET));
      out.add(Arguments.of(path, "tronqué", SECRET.substring(1)));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("refusedOnImport")
  @DisplayName(
      "SC-IMPORT-048 — /internal/imports/trello : tout autre secret que celui d'import → 401, rien d'écrit")
  void otherSecretsRefused(String path, String label, String secret) {
    Map<String, Object> before = everything();
    RawExchange r = rawInternal("POST", path, secret, null, command());
    assertThat(r.status()).as(r.body()).isEqualTo(401);
    assertThat(json(r.body())).isEqualTo(json(DENIED));
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-048 — un JWT valide ne remplace jamais le secret d'import")
  void jwtRefused() {
    RawExchange r = rawInternal("POST", PATH, null, alice(), command());
    assertThat(r.status()).isEqualTo(401);
    assertThat(json(r.body())).isEqualTo(json(DENIED));
  }

  @ParameterizedTest
  @ValueSource(strings = {"aleatoire-000000000000000000000000000000", "identity"})
  @DisplayName(
      "SC-IMPORT-048 — le secret passe avant tout : sans clé, corps illisible ou de plus de 64 Mio → 401")
  void secretBeforeEverything(String which) {
    String secret = "identity".equals(which) ? IDENTITY_TO_BOARD_SECRET : which;
    assertThat(rawInternal("POST", PATH, secret, null, "{").status()).isEqualTo(401);
    byte[] huge = new byte[64 * 1024 * 1024 + 1];
    try (ImportSocket socket = new ImportSocket(port, secret, null, huge.length)) {
      socket.writeInBackground(huge, false);
      assertThat(socket.answer().status()).isEqualTo(401);
    }
  }

  @ParameterizedTest
  @MethodSource("importPaths")
  @DisplayName("SC-IMPORT-048 — le secret d'import ouvre /internal/imports/trello, encodé ou non")
  void importSecretAccepted(String path) {
    var request =
        java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path))
            .header("X-Internal-Secret", SECRET)
            .header("Idempotency-Key", key())
            .header("Content-Type", "application/json")
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(command()))
            .build();
    try (var client = java.net.http.HttpClient.newHttpClient()) {
      var r = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
      assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  static Stream<String> importPaths() {
    return IMPORT_PATHS.stream();
  }

  static Stream<String> claimPaths() {
    return CLAIM_PATHS.stream();
  }

  @ParameterizedTest
  @MethodSource("claimPaths")
  @DisplayName(
      "SC-IMPORT-048 — le claim n'accepte que le secret d'identity : secret d'import → 401")
  void claimRefusesImportSecret(String path) {
    RawExchange refused = rawInternal("POST", path, SECRET, null, CLAIM);
    assertThat(refused.status()).isEqualTo(401);
    assertThat(json(refused.body())).isEqualTo(json(DENIED));
    assertThat(rawInternal("POST", path, IDENTITY_TO_BOARD_SECRET, null, CLAIM).status())
        .isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-048 — /internal/imports/trello/1/abandon : 400 (files vide) avec le secret d'import, 401 sans")
  void abandonNotDeclared() {
    String path = "/internal/imports/trello/1/abandon";
    assertThat(rawInternal("POST", path, SECRET, null, "{\"files\":[]}").status()).isEqualTo(400);
    assertThat(rawInternal("POST", path, null, null, "{\"files\":[]}").status()).isEqualTo(401);
  }
}

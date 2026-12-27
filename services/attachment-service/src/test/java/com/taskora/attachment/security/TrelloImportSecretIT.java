package com.taskora.attachment.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T4Http;
import com.taskora.attachment.support.T4WebTestBase;
import com.taskora.attachment.support.TrelloImport;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-IMPORT-056 (critique) — {@code /internal/imports/**} est fermé sans secret d'import, et chaque
 * appelant a son secret. Chaque classe imbriquée a ses propriétés, donc son démarrage capturé.
 */
class TrelloImportSecretIT {
  private static final String NAME = "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT";
  private static final String SHORT = "court-mais-reconnaissable";
  private static final List<String> FILES =
      List.of(TrelloImport.PATH, "/%69nternal/imports/files", "/internal/imports/%66iles");

  private abstract static class Base extends T4WebTestBase {
    @Override
    protected com.taskora.attachment.support.T2Storage storage() {
      return com.taskora.attachment.support.T2Storage.local();
    }

    void assertDeniedUnread(String path, String... headerLines) {
      assertThat(T4Http.statusWithoutBody(port, path, headerLines))
          .as("%s : 401 sans attendre le corps annoncé", path)
          .isEqualTo(401);
    }

    static List<String> lines(CapturedOutput output) {
      return output.getAll().lines().filter(l -> l.contains(NAME)).toList();
    }
  }

  @Nested
  class Configured extends Base {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      var overrides = localDriver();
      overrides.put(NAME, () -> TrelloImport.SECRET);
      configure(r, overrides);
    }

    static Stream<Arguments> refused() {
      List<Arguments> out = new ArrayList<>();
      for (String path : FILES) {
        out.add(Arguments.of(path, "absent", null));
        out.add(Arguments.of(path, "vide", ""));
        out.add(Arguments.of(path, "secret de board", SECRET));
        out.add(Arguments.of(path, "tronqué", TrelloImport.SECRET.substring(1)));
      }
      return out.stream();
    }

    @ParameterizedTest(name = "{0} — {1}")
    @MethodSource("refused")
    @DisplayName("SC-IMPORT-056 tout autre secret que celui d'import : 401, corps non lu")
    void otherSecretsRefused(String path, String label, String secret) {
      if (secret == null) {
        assertDeniedUnread(path);
      } else {
        assertDeniedUnread(path, "X-Internal-Secret: " + secret);
      }
    }

    @Test
    @DisplayName("SC-IMPORT-056 un JWT valide ne remplace jamais le secret d'import")
    void jwtRefused() {
      T1Data.accessWorld();
      assertDeniedUnread(
          TrelloImport.PATH, "Authorization: Bearer " + Jwt.symfony(T1Data.email(T1Data.ALICE)));
    }

    @ParameterizedTest
    @MethodSource("files")
    @DisplayName("SC-IMPORT-056 le secret d'import ouvre /internal/imports/files, encodé ou non")
    void importSecretAccepted(String path) {
      var r =
          T4Http.send(port, "POST", path, new byte[0], "X-Internal-Secret", TrelloImport.SECRET);
      // Sans clé d'idempotence ni corps : refus du formulaire, et non du secret.
      assertThat(r.status()).as(r.text()).isEqualTo(400);
    }

    static Stream<String> files() {
      return FILES.stream();
    }

    @ParameterizedTest
    @MethodSource("otherPaths")
    @DisplayName("SC-IMPORT-056 autres chemins de /internal/imports/** : 404 avec le bon secret")
    void otherPathsAreNotFound(String method, String path) {
      var r =
          T4Http.send(port, method, path, new byte[0], "X-Internal-Secret", TrelloImport.SECRET);
      assertThat(r.status()).as(r.text()).isEqualTo(404);
      assertThat(T4Http.send(port, method, path, new byte[0]).status()).isEqualTo(401);
    }

    static Stream<Arguments> otherPaths() {
      return Stream.of(
          Arguments.of("GET", "/internal/imports/files"),
          Arguments.of("DELETE", "/internal/imports/files"),
          Arguments.of("POST", "/internal/imports/files/x"),
          Arguments.of("POST", "/internal/imports/trello"),
          Arguments.of("POST", "/internal/imports"));
    }

    @ParameterizedTest
    @MethodSource("storagePaths")
    @DisplayName("SC-IMPORT-056 le secret d'import est refusé sur les endpoints de stockage")
    void importSecretRefusedOnStorage(String path) {
      var r =
          T4Http.send(
              port,
              "POST",
              path,
              "{\"keys\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
              "X-Internal-Secret",
              TrelloImport.SECRET,
              "Content-Type",
              "application/json");
      assertThat(r.status()).isEqualTo(401);
      assertThat(r.text()).isEqualTo(DENIED);
    }

    static Stream<String> storagePaths() {
      return Stream.of(INSPECT, RELEASE, thumbnailPath(1));
    }

    @Test
    @DisplayName("SC-IMPORT-056 le refus sur l'import est le corps d'accès interne refusé")
    void deniedBody() {
      var r =
          T4Http.send(port, "POST", TrelloImport.PATH, new byte[0], "X-Internal-Secret", SECRET);
      assertThat(r.status()).isEqualTo(401);
      assertThat(r.text()).isEqualTo(DENIED);
      assertThat(RawHttp.send(port, "GET", TrelloImport.PATH).status()).isEqualTo(401);
    }
  }

  /** Secret refusé : le service démarre, 401 à tout, et journalise le nom de la variable. */
  private abstract static class Closed extends Base {
    void assertClosed(String... secrets) {
      for (String secret : secrets) {
        for (String path : FILES) {
          assertDeniedUnread(path, "X-Internal-Secret: " + secret);
        }
      }
      // La chaîne de board ne change pas.
      assertThat(inspect(List.of()).status()).isNotEqualTo(401);
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class Absent extends Closed {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      configure(r, localDriver());
    }

    @Test
    @DisplayName("SC-IMPORT-056 secret absent : démarre, 401 à tout, INFO nommant la variable")
    void absent(CapturedOutput output) {
      assertClosed(SECRET, "", TrelloImport.SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" INFO "));
      assertThat(lines(output)).noneMatch(l -> l.contains(" ERROR "));
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class TooShort extends Closed {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      var overrides = localDriver();
      overrides.put(NAME, () -> SHORT);
      configure(r, overrides);
    }

    @Test
    @DisplayName("SC-IMPORT-056 secret court : démarre, 401 même avec lui, ERROR sans valeur")
    void tooShort(CapturedOutput output) {
      assertClosed(SHORT, SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" ERROR "));
      assertThat(output.getAll()).doesNotContain(SHORT);
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class SameAsBoard extends Closed {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      var overrides = localDriver();
      overrides.put(NAME, () -> SECRET);
      configure(r, overrides);
    }

    @Test
    @DisplayName("SC-IMPORT-056 secret égal à celui de board : 401 sur l'import, ERROR sans valeur")
    void sameAsBoard(CapturedOutput output) {
      assertClosed(SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" ERROR "));
      assertThat(output.getAll()).doesNotContain(SECRET);
    }
  }
}

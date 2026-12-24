package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * SC-IMPORT-048 — secret d'import absent, court ou égal à un autre secret : board démarre, répond
 * 401 à tout appel d'import et le journalise (ERROR, ou INFO s'il est absent) sans valeur. Chaque
 * classe a ses propres propriétés, donc son propre démarrage capturé.
 */
class TrelloImportClosedEndpointIT {
  private static final String NAME = "INTERNAL_SECRET_IMPORT_TO_BOARD";
  private static final String SHORT = "court-mais-reconnaissable";

  /** Contexte fermé après chaque classe : son pool de connexions est rendu à la base partagée. */
  @DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
  private abstract static class Closed extends ApiTestBase {
    void assertClosed(String... secrets) {
      for (String secret : secrets) {
        var r =
            rawInternal(
                "POST",
                "/internal/imports/trello",
                secret,
                null,
                new String(ImportCommands.bytes(ImportCommands.small()), StandardCharsets.UTF_8));
        assertThat(r.status()).as(r.body()).isEqualTo(401);
      }
    }

    static List<String> lines(CapturedOutput output) {
      return output.getAll().lines().filter(l -> l.contains(NAME)).toList();
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  @TestPropertySource(properties = "it.context=import-secret-absent")
  class Absent extends Closed {
    @Test
    @DisplayName("SC-IMPORT-048 — secret absent : démarre, 401 à tout, INFO et aucun ERROR")
    void absent(CapturedOutput output) {
      assertClosed(
          IDENTITY_TO_BOARD_SECRET, BOARD_TO_SYMFONY_SECRET, "", UUID.randomUUID().toString());
      assertThat(lines(output)).anyMatch(l -> l.contains(" INFO "));
      assertThat(lines(output)).noneMatch(l -> l.contains(" ERROR "));
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  @TestPropertySource(properties = NAME + "=" + SHORT)
  class TooShort extends Closed {
    @Test
    @DisplayName(
        "SC-IMPORT-048 — secret de moins de 32 caractères : démarre, 401 même avec lui, ERROR sans valeur")
    void tooShort(CapturedOutput output) {
      assertClosed(SHORT, IDENTITY_TO_BOARD_SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" ERROR "));
      assertThat(output.getAll()).doesNotContain(SHORT);
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class SameAsIdentity extends Closed {
    @DynamicPropertySource
    static void importSecret(DynamicPropertyRegistry registry) {
      registry.add(NAME, () -> IDENTITY_TO_BOARD_SECRET);
    }

    @Test
    @DisplayName(
        "SC-IMPORT-048 — secret égal à celui d'identity : démarre, 401 sur l'import, ERROR sans valeur")
    void sameAsIdentity(CapturedOutput output) {
      assertClosed(IDENTITY_TO_BOARD_SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" ERROR "));
      assertThat(output.getAll()).doesNotContain(IDENTITY_TO_BOARD_SECRET);
    }
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class SameAsSymfony extends Closed {
    @DynamicPropertySource
    static void importSecret(DynamicPropertyRegistry registry) {
      registry.add(NAME, () -> BOARD_TO_SYMFONY_SECRET);
    }

    @Test
    @DisplayName(
        "SC-IMPORT-048 — secret égal à board-to-symfony : démarre, 401 sur l'import, ERROR sans valeur")
    void sameAsSymfony(CapturedOutput output) {
      assertClosed(BOARD_TO_SYMFONY_SECRET);
      assertThat(lines(output)).anyMatch(l -> l.contains(" ERROR "));
      assertThat(output.getAll()).doesNotContain(BOARD_TO_SYMFONY_SECRET);
    }
  }
}

package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.SignupTokens;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-PROD-106 : {@code signupToken} dans la réponse « invité » de POST /api/boards/{id}/members.
 */
class SignupLinkIT {
  private static final String PATH = "/api/boards/101/members";
  private static final String SECRET = "test-signup-secret-0123456789abcdef";
  private static final String INVITERS = " ALICE@Exemple.TEST , autre@exemple.test";
  private static final String INVITED = "nouveau@exemple.test";

  private static List<String> keys(JsonNode node) {
    return new ArrayList<>(node.propertyNames());
  }

  @Nested
  @ExtendWith(OutputCaptureExtension.class)
  class Configured extends ApiTestBase {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> SECRET);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName(
        "SC-PROD-106 appelant listé : jeton de 7 jours vérifiable pour l'e-mail normalisé, non"
            + " journalisé")
    void listedCaller(CapturedOutput output) {
      Response r = post(alice(), PATH, "{\"email\":\" Nouveau@Exemple.TEST \"}");
      assertStatus(r, 202);
      JsonNode body = json(r);
      assertThat(keys(body)).containsExactlyInAnyOrder("status", "message", "signupToken");
      assertThat(body.get("status").asString()).isEqualTo("invited");

      String token = body.get("signupToken").asString();
      assertThat(token).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
      String[] parts = token.split("\\.");
      assertThat(parts[1]).isEqualTo(SignupTokens.signature(SECRET, parts[0]));
      JsonNode claims = SignupTokens.claims(token);
      assertThat(claims.get("v").asInt()).isEqualTo(1);
      assertThat(claims.get("p").asString()).isEqualTo("signup");
      assertThat(claims.get("e").asString()).isEqualTo(INVITED);
      assertThat(claims.get("x").asLong())
          .isEqualTo(Fixture.NOW.plus(Duration.ofDays(7)).getEpochSecond());

      assertThat(output.getAll()).doesNotContain(token).doesNotContain(SECRET);
    }

    @Test
    @DisplayName("SC-PROD-106 hors liste (admin) : invitation créée, clé signupToken absente")
    void unlistedCaller() {
      Response r = post(bruno(), PATH, "{\"email\":\"" + INVITED + "\"}");
      assertStatus(r, 202);
      assertThat(keys(json(r))).containsExactlyInAnyOrder("status", "message");
      assertThat(
              count(
                  "SELECT COUNT(*) FROM taskora.invitation WHERE board_id = 101 AND email = ?",
                  INVITED))
          .isEqualTo(1);
    }

    @Test
    @DisplayName("SC-PROD-106 compte existant (201) et 409 : pas de clé signupToken")
    void noTokenOutsideInvitation() {
      Response added = post(alice(), PATH, "{\"email\":\"dora@exemple.test\"}");
      assertStatus(added, 201);
      assertThat(keys(json(added))).containsExactlyInAnyOrder("status", "member");

      assertStatus(post(alice(), PATH, "{\"email\":\"" + INVITED + "\"}"), 202);
      for (String email : new String[] {INVITED, "dora@exemple.test"}) {
        Response conflict = post(alice(), PATH, "{\"email\":\"" + email + "\"}");
        assertStatus(conflict, 409);
        assertThat(keys(json(conflict))).containsExactly("error");
      }
    }
  }

  /** Configurations sans lien : board démarre et invite comme avant. */
  @ExtendWith(OutputCaptureExtension.class)
  abstract static class NoLink extends ApiTestBase {
    final void invitesWithoutToken(CapturedOutput output, String secret) {
      Response r = post(alice(), PATH, "{\"email\":\"" + INVITED + "\"}");
      assertStatus(r, 202);
      assertThat(keys(json(r))).containsExactlyInAnyOrder("status", "message");
      assertThat(count("SELECT COUNT(*) FROM taskora.invitation WHERE email = ?", INVITED))
          .isEqualTo(1);
      if (!secret.isEmpty()) {
        assertThat(output.getAll())
            .as("cause journalisée, sans valeur")
            .contains("SIGNUP_INVITE_SECRET")
            .doesNotContain(secret);
      }
      assertThat(output.getAll())
          .doesNotContain(IDENTITY_TO_BOARD_SECRET)
          .doesNotContain(BOARD_TO_SYMFONY_SECRET)
          .doesNotContain(BOARD_TO_ATTACHMENT_SECRET)
          .doesNotContain(BoardDatabase.BOARD_PASSWORD);
    }
  }

  @Nested
  class EmptyList extends NoLink {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> SECRET);
      r.add("TASKORA_INVITERS", () -> "");
    }

    @Test
    @DisplayName("SC-PROD-106 liste vide : aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, "");
    }
  }

  @Nested
  class NoSecret extends NoLink {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> "");
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret absent : board démarre, aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, "");
    }
  }

  @Nested
  class ShortSecret extends NoLink {
    private static final String SHORT = "secret-de-31-caracteres-7f3a9c1";

    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> SHORT);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret de 31 caractères : board démarre, aucun lien")
    void noToken(CapturedOutput output) {
      assertThat(SHORT).hasSize(31);
      invitesWithoutToken(output, SHORT);
    }
  }

  @Nested
  class SameAsIdentitySecret extends NoLink {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> IDENTITY_TO_BOARD_SECRET);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret égal à INTERNAL_SECRET_IDENTITY_TO_BOARD : aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, IDENTITY_TO_BOARD_SECRET);
    }
  }

  @Nested
  class SameAsNotificationSecret extends NoLink {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> BOARD_TO_SYMFONY_SECRET);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret égal à INTERNAL_SECRET_BOARD_TO_NOTIFICATION : aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, BOARD_TO_SYMFONY_SECRET);
    }
  }

  @Nested
  class SameAsAttachmentSecret extends NoLink {
    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("SIGNUP_INVITE_SECRET", () -> BOARD_TO_ATTACHMENT_SECRET);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret égal à INTERNAL_SECRET_BOARD_TO_ATTACHMENT : aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, BOARD_TO_ATTACHMENT_SECRET);
    }
  }

  @Nested
  class SameAsImportSecret extends NoLink {
    private static final String IMPORT = "test-import-to-board-0123456789abcdef";

    @DynamicPropertySource
    static void signup(DynamicPropertyRegistry r) {
      r.add("INTERNAL_SECRET_IMPORT_TO_BOARD", () -> IMPORT);
      r.add("SIGNUP_INVITE_SECRET", () -> IMPORT);
      r.add("TASKORA_INVITERS", () -> INVITERS);
    }

    @Test
    @DisplayName("SC-PROD-106 secret égal à INTERNAL_SECRET_IMPORT_TO_BOARD : aucun lien")
    void noToken(CapturedOutput output) {
      invitesWithoutToken(output, IMPORT);
    }
  }
}

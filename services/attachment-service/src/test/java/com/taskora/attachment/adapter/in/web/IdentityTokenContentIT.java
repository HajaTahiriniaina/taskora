package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-039 (critique) — {@code /content} avec un jeton d'identity-service ({@code uid} et
 * {@code username}), de bout en bout contre MariaDB (réserve R3 de la recette T1), pilote local.
 */
class IdentityTokenContentIT extends T1WebTestBase {
  private static final byte[] BYTES =
      "pièce lue avec un jeton d'identity".getBytes(StandardCharsets.UTF_8);
  private static final int PIECE = 9701;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    String key = T1Data.key("identity.pdf");
    T1Data.attachment(PIECE, 9501, "identity.pdf", key, BYTES.length);
    T1Data.local().put(key, BYTES);
  }

  private Response contentWith(String token) {
    return get(content(PIECE), "Authorization: Bearer " + token);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — jeton identity d'un membre : 200, octets exacts")
  void memberWithUid() {
    for (int member : new int[] {T1Data.ALICE, T1Data.BOB}) {
      Response r = contentWith(Jwt.identity(T1Data.email(member), member));
      assertThat(r.status()).isEqualTo(200);
      assertThat(r.header("Content-Length")).isEqualTo(String.valueOf(BYTES.length));
      assertThat(r.body()).isEqualTo(BYTES);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — uid d'un membre et username d'un autre compte : 401 « Invalid JWT Token » +"
          + " WWW-Authenticate, aucune lecture du stockage")
  void uidAndUsernameOfDifferentAccounts() {
    // Membre / non-membre, non-membre / membre, deux membres : aucune des deux revendications ne
    // l'emporte sur l'autre.
    int[][] pairs = {
      {T1Data.ALICE, T1Data.EVE}, {T1Data.EVE, T1Data.ALICE}, {T1Data.ALICE, T1Data.BOB}
    };
    for (int[] pair : pairs) {
      T1Instrumentation.reset();
      Response r = contentWith(Jwt.identity(T1Data.email(pair[1]), pair[0]));
      ContentContract.assertLexik401(r, "Invalid JWT Token");
      assertThat(T1Instrumentation.storageCalls()).isEmpty();
    }
  }

  @Test
  @DisplayName("SC-ATTACH-039 — jeton identity, username en majuscules : 200 (collation)")
  void uppercaseUsername() {
    String upper = T1Data.email(T1Data.ALICE).toUpperCase(Locale.ROOT);
    Response r = contentWith(Jwt.identity(upper, T1Data.ALICE));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.body()).isEqualTo(BYTES);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — uid inconnu (username d'un membre) : 401 identique à celui d'un compte"
          + " inconnu, aucune lecture du stockage")
  void unknownUid() {
    Response reference = contentWith(Jwt.unknownUser());
    T1Instrumentation.reset();
    Response r = contentWith(Jwt.identity(T1Data.email(T1Data.ALICE), 999_999_999));
    assertThat(r.status()).isEqualTo(401).isEqualTo(reference.status());
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.header("Content-Type")).isEqualTo(reference.header("Content-Type"));
    assertThat(r.header("Cache-Control")).isEqualTo(reference.header("Cache-Control"));
    assertThat(r.text()).isEqualTo(reference.text());
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — jeton identity d'un non-membre : 404 « Ressource introuvable. », aucune"
          + " lecture du stockage")
  void nonMember() {
    T1Instrumentation.reset();
    Response r = contentWith(Jwt.identity(T1Data.email(T1Data.EVE), T1Data.EVE));
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }
}

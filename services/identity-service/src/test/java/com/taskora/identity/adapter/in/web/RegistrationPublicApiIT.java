package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.OpenApiValidation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MvcResult;

/** SC-PROD-104 : mode public (configuration commune des tests), sans SIGNUP_INVITE_SECRET. */
class RegistrationPublicApiIT extends ApiTestBase {
  @Test
  @DisplayName("SC-PROD-104 GET /api/auth/config annonce le mode public, sans authentification")
  void config() throws Exception {
    MvcResult r = mvc.perform(get("/api/auth/config")).andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    assertThat(json(r)).isEqualTo(JSON.readTree("{\"registration\":\"public\"}"));
    OpenApiValidation.assertResponseConforms(r);
  }

  @ParameterizedTest(name = "inviteToken = {0}")
  @ValueSource(
      strings = {"null", "42", "true", "[\"a\"]", "{\"a\":\"b\"}", "\"\"", "\"pas-un-jeton\""})
  @DisplayName("SC-PROD-104 inviteToken de tout type ignoré : 201, puis 409 comme avant")
  void anyInviteTokenIgnored(String raw) throws Exception {
    String body =
        "{\"name\":\"Camille\",\"email\":\"camille@exemple.test\",\"password\":\"motdepasse\","
            + "\"inviteToken\":"
            + raw
            + "}";
    MvcResult created = postJson("/api/auth/register", body);
    assertThat(created.getResponse().getStatus()).isEqualTo(201);
    OpenApiValidation.assertResponseConforms(created);
    assertError(
        postJson("/api/auth/register", body),
        409,
        "Un compte existe déjà avec cette adresse e-mail.");
  }

  @Test
  @DisplayName("SC-PROD-108 sans SIGNUP_INVITE_SECRET, aucun lien de mot de passe n'est accepté")
  void resetRefusedWithoutSecret() throws Exception {
    assertThat(register("Camille", "camille@exemple.test", "motdepasse").getResponse().getStatus())
        .isEqualTo(201);
    String hash = storedHash("camille@exemple.test");
    // Signé avec une clé dérivée d'un secret vide équivalent (un octet nul).
    String forged =
        LinkTokenForge.sign(
            LinkTokenForge.resetKey("\0", hash),
            "reset",
            LinkTokenForge.payload(
                "reset", "camille@exemple.test", CLOCK.instant().getEpochSecond() + 600));
    assertError(
        postJson(
            "/api/auth/password-reset",
            "{\"token\":\"" + forged + "\",\"password\":\"nouveaumdp1\"}"),
        400,
        "Ce lien n'est plus valable. Demandez-en un nouveau.");
    assertThat(storedHash("camille@exemple.test")).isEqualTo(hash);
  }
}

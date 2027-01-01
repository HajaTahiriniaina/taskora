package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.taskora.identity.support.MariaDbContainerSupport;
import com.taskora.identity.support.MobileSessionTestBase;
import com.taskora.identity.support.MobileSessions;
import com.taskora.identity.support.OpenApiValidation;
import com.taskora.identity.support.TokenFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** SC-MOB-020 à 027 : ouverture, renouvellement et fermeture d'une session mobile. */
class MobileSessionApiIT extends MobileSessionTestBase {

  private static long accessLifetime(MvcResult r) {
    JsonNode claims = JSON.readTree(TokenFactory.decodePart(json(r).get("token").asString(), 1));
    return claims.get("exp").asLong() - claims.get("iat").asLong();
  }

  private static Instant expiry(MvcResult r) {
    return Instant.parse(json(r).get("refreshExpiresAt").asString());
  }

  private static Instant inDays(long days) {
    return CLOCK.instant().plus(Duration.ofDays(days));
  }

  private static void assertSession(MvcResult r, String email) {
    assertThat(r.getResponse().getStatus()).as(body(r)).isEqualTo(200);
    OpenApiValidation.assertResponseConforms(r);
    assertThat(json(r).propertyNames())
        .containsExactly("token", "refreshToken", "refreshExpiresAt", "user");
    assertThat(json(r).get("refreshToken").asString()).matches("[A-Za-z0-9_-]{43}");
    assertThat(accessLifetime(r)).isEqualTo(3_600);
    assertUserJson(json(r).get("user"), "Camille", email, null);
    assertThat(r.getResponse().getHeader("Cache-Control")).contains("no-store");
  }

  @Test
  @DisplayName("SC-MOB-020 sans refresh: true, aucune ligne de session")
  void webWritesNothing() throws Exception {
    for (String extra :
        List.of("", ",\"refresh\":false", ",\"refresh\":\"true\"", ",\"refresh\":1")) {
      MvcResult r =
          postJson(
              "/api/auth/login",
              "{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"" + extra + "}");
      assertThat(r.getResponse().getStatus()).isEqualTo(200);
      OpenApiValidation.assertResponseConforms(r);
    }
    mobileLogin("mauvais-mdp");

    assertThat(sessions()).isZero();
    assertThat(count("SELECT COUNT(*) FROM identity.refresh_token")).isZero();
  }

  @Test
  @DisplayName("SC-MOB-021 refresh: true : jeton d'accès d'une heure, 60 jours, empreinte seule")
  void open() throws Exception {
    MvcResult r = mobileLogin(PASSWORD);

    assertSession(r, EMAIL);
    assertThat(expiry(r)).isEqualTo(inDays(60));
    assertThat(json(r).get("refreshExpiresAt").asString())
        .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z");
    assertThat(me(json(r).get("token").asString()).getResponse().getStatus()).isEqualTo(200);
    String token = refreshToken(r);
    Map<String, Object> row = query("SELECT * FROM identity.refresh_session").getFirst();
    assertThat(row.get("current_token")).isEqualTo(MobileSessions.sha256(token));
    assertThat(row.get("previous_token")).isNull();
    assertThat(row.get("password_fingerprint")).isEqualTo(MobileSessions.sha256(storedHash(EMAIL)));
    assertThat(query("SELECT token_hash FROM identity.refresh_token"))
        .extracting(t -> t.get("token_hash"))
        .containsExactly(MobileSessions.sha256(token));
    assertThat(row.values().toString()).doesNotContain(token);
  }

  @Test
  @DisplayName("SC-MOB-021 mauvais mot de passe avec refresh: true : même refus que le web")
  void openRefused() throws Exception {
    MvcResult r = mobileLogin("mauvais-mdp");

    assertAuthError(r, "Invalid credentials.");
    assertThat(body(r)).isEqualTo(body(login(EMAIL, "mauvais-mdp")));
  }

  @Test
  @DisplayName("SC-MOB-022 renouvellement : nouveau couple, profil à jour, 60 jours de plus")
  void renew() throws Exception {
    String first = openSession();
    CLOCK.advance(Duration.ofDays(10));
    MariaDbContainerSupport.rootExecute(
        List.of("UPDATE identity.user_account SET email = 'nouvelle@exemple.test'"));

    MvcResult r = refresh(first);

    assertSession(r, "nouvelle@exemple.test");
    assertThat(refreshToken(r)).isNotEqualTo(first);
    assertThat(expiry(r)).isEqualTo(inDays(60));
    assertThat(json(me(json(r).get("token").asString())).get("email").asString())
        .isEqualTo("nouvelle@exemple.test");
  }

  @Test
  @DisplayName("SC-MOB-022 plafond de 365 jours depuis la connexion, puis refus")
  void cappedAtOneYear() throws Exception {
    Instant end = inDays(365);
    String token = openSession();
    for (int i = 0; i < 7; i++) {
      CLOCK.advance(Duration.ofDays(50));
      MvcResult r = refresh(token);
      token = refreshToken(r);
      assertThat(expiry(r)).isBeforeOrEqualTo(end);
    }
    CLOCK.set(end.minusSeconds(1));
    MvcResult last = refresh(token);
    assertThat(expiry(last)).isEqualTo(end);
    CLOCK.set(end);
    assertRefused(refresh(refreshToken(last)));
  }

  @Test
  @DisplayName("SC-MOB-022 60 jours sans utilisation : refus")
  void idle() throws Exception {
    String token = openSession();
    CLOCK.advance(Duration.ofDays(60));

    assertRefused(refresh(token));
  }

  @Test
  @DisplayName("SC-MOB-023 réponse perdue : la session continue, le remplaçant ne vaut plus rien")
  void lostAnswer() throws Exception {
    String first = openSession();
    final String lost = refreshToken(refresh(first));

    String second = refreshToken(refresh(first));
    String third = refreshToken(refresh(second));

    assertThat(liveSessions()).isEqualTo(1);
    assertRefused(refresh(lost));
    assertRefused(refresh(third));
  }

  @Test
  @DisplayName("SC-MOB-024 jeton déjà remplacé et servi : 401, session révoquée, les autres vivent")
  void reuse() throws Exception {
    String other = openSession();
    String first = openSession();
    String second = refreshToken(refresh(first));
    String third = refreshToken(refresh(second));

    assertRefused(refresh(first));

    assertThat(liveSessions()).as("révocation gardée malgré le 401").isEqualTo(1);
    assertRefused(refresh(third));
    assertRefused(refresh(second));
    assertThat(refresh(other).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-025 mot de passe changé, puis réinitialisé : toutes les sessions tombent")
  void passwordChange() throws Exception {
    registeredToken("Denis", "denis@exemple.test", PASSWORD);
    String denis =
        refreshToken(
            postJson("/api/auth/login", MobileSessions.loginBody("denis@exemple.test", PASSWORD)));
    final List<String> before = List.of(openSession(), openSession());

    assertThat(patchMe(webToken, CHANGE_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    for (String token : before) {
      assertRefused(refresh(token));
    }

    String afterChange = refreshToken(mobileLogin(NEW_PASSWORD));
    assertThat(resetPassword("troisiememdp1").getResponse().getStatus()).isEqualTo(204);
    assertRefused(refresh(afterChange));
    assertThat(refresh(denis).getResponse().getStatus()).as("autre compte").isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-025 nom changé ou mot de passe refusé : les sessions continuent")
  void otherProfileUpdates() throws Exception {
    String token = openSession();
    patchMe(webToken, "{\"name\":\"Camille\",\"avatarColor\":\"#0EA5E9\"}");
    patchMe(webToken, "{\"currentPassword\":\"faux\",\"newPassword\":\"" + NEW_PASSWORD + "\"}");

    assertThat(refresh(token).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-025 mot de passe changé hors de ce code (image précédente, reprise) : refus")
  void passwordChangedElsewhere() throws Exception {
    String token = openSession();
    MariaDbContainerSupport.rootExecute(
        List.of("UPDATE identity.user_account SET password_hash = '$2y$04$autre'"));

    assertRefused(refresh(token));
    assertThat(liveSessions()).isZero();
  }

  @Test
  @DisplayName("SC-MOB-027 compte supprimé : refus, sessions et empreintes effacées")
  void deletedAccount() throws Exception {
    String token = openSession();
    refresh(token);
    MariaDbContainerSupport.rootExecute(List.of("DELETE FROM identity.user_account"));

    assertRefused(refresh(token));
    assertThat(logout(token).getResponse().getStatus()).isEqualTo(204);
    assertThat(sessions()).isZero();
    assertThat(count("SELECT COUNT(*) FROM identity.refresh_token")).isZero();
  }

  @Test
  @DisplayName(
      "SC-MOB-026 déconnexion : 204 sans corps, la session et ses jetons ne valent plus rien")
  void close() throws Exception {
    String other = openSession();
    String first = openSession();
    String second = refreshToken(refresh(first));

    MvcResult r = logout(second);

    assertThat(r.getResponse().getStatus()).isEqualTo(204);
    assertThat(body(r)).isEmpty();
    OpenApiValidation.assertResponseConforms(r);
    assertRefused(refresh(second));
    assertRefused(refresh(first));
    assertThat(logout(second).getResponse().getStatus()).as("deuxième fois").isEqualTo(204);
    assertThat(refresh(other).getResponse().getStatus()).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "   ",
        "{}",
        "[]",
        "null",
        "pas du json",
        "{\"refreshToken\":null}",
        "{\"refreshToken\":42}",
        "{\"refreshToken\":true}",
        "{\"refreshToken\":[\"JETON\"]}",
        "{\"refreshToken\":{\"refreshToken\":\"JETON\"}}",
        "{\"refreshToken\":\"\"}",
        "{\"refreshToken\":\"JETON \"}",
        "{\"refreshToken\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}",
        "{\"refreshToken\":\"ACCES\"}",
        "{\"refreshtoken\":\"JETON\"}",
        "{\"refreshToken\":\"JETON\",\"refreshToken\":\"JETON\"}",
        "{\"refreshToken\":\"x\",\"refreshToken\":\"JETON\"}",
        "{\"refreshToken\":\"JETON\"} {}",
        "{\"refreshToken\":\"JETON\""
      })
  @DisplayName("SC-MOB-026, 027 corps inutilisable : 401 ou 204, rien d'écrit, session intacte")
  void unusableBody(String template) throws Exception {
    String token = openSession();
    String body = template.replace("JETON", token).replace("ACCES", webToken);
    final Object before = query("SELECT * FROM identity.refresh_session");

    assertRefused(postJson(MobileSessions.REFRESH, body));
    MvcResult closed = postJson(MobileSessions.LOGOUT, body);

    assertThat(closed.getResponse().getStatus()).isEqualTo(204);
    assertThat(body(closed)).isEmpty();
    assertThat(query("SELECT * FROM identity.refresh_session")).isEqualTo(before);
    assertThat(refresh(token).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-027 imbrication de 60 000 crochets : 401, jamais 500")
  void deepNesting() throws Exception {
    assertRefused(postJson(MobileSessions.REFRESH, "{\"refreshToken\":" + "[".repeat(60_000)));
  }

  @Test
  @DisplayName("SC-MOB-027 corps de plus de 64 Kio : 413 sur les deux routes, rien d'écrit")
  void tooLarge() throws Exception {
    String token = openSession();
    String body = "{\"refreshToken\":\"" + token + "\",\"pad\":\"" + "x".repeat(65_536) + "\"}";

    for (String route : List.of(MobileSessions.REFRESH, MobileSessions.LOGOUT)) {
      assertError(postJson(route, body), 413, "Corps de requête trop volumineux.");
    }
    assertThat(refresh(token).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-027 jeton de rafraîchissement en Authorization : 401 sur /api/me")
  void refreshTokenIsNotAnAccessToken() throws Exception {
    assertAuthError(me(openSession()), "Invalid JWT Token");
  }

  @Test
  @DisplayName("SC-MOB-027 le jeton se lit dans le corps seulement : ni en-tête, ni adresse")
  void tokenOnlyInBody() throws Exception {
    String token = openSession();

    assertRefused(
        mvc.perform(post(MobileSessions.REFRESH).header("Authorization", "Bearer " + token))
            .andReturn());
    assertRefused(
        mvc.perform(post(MobileSessions.REFRESH).queryParam("refreshToken", token)).andReturn());
    assertRefused(
        mvc.perform(post(MobileSessions.REFRESH).param("refreshToken", token)).andReturn());
    assertThat(mvc.perform(get(MobileSessions.REFRESH)).andReturn().getResponse().getStatus())
        .isEqualTo(405);
  }

  @Test
  @DisplayName("SC-MOB-022 jeton d'accès expiré ou illisible en en-tête : ignoré par /refresh")
  void authorizationIsIgnored() throws Exception {
    MvcResult r =
        mvc.perform(
                post(MobileSessions.REFRESH)
                    .header("Authorization", "Bearer " + TOKENS.expired(EMAIL))
                    .content(MobileSessions.tokenBody(openSession())))
            .andReturn();

    assertSession(r, EMAIL);
  }
}

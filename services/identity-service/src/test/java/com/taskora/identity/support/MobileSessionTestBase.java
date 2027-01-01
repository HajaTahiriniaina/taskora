package com.taskora.identity.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** Un compte, et les trois routes des sessions mobiles. */
public abstract class MobileSessionTestBase extends ApiTestBase {
  protected static final String EMAIL = "camille@exemple.test";
  protected static final String PASSWORD = "ancienmdp1";
  protected static final String NEW_PASSWORD = "nouveaumdp1";
  protected static final String CHANGE_PASSWORD =
      "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}";

  /** Jeton d'accès du web, émis à l'inscription. */
  protected String webToken;

  @DynamicPropertySource
  static void linkSecret(DynamicPropertyRegistry r) {
    r.add("SIGNUP_INVITE_SECRET", () -> LinkTokenForge.SECRET);
  }

  @BeforeEach
  void account() throws Exception {
    webToken = registeredToken("Camille", EMAIL, PASSWORD);
  }

  protected MvcResult mobileLogin(String password) throws Exception {
    return postJson("/api/auth/login", MobileSessions.loginBody(EMAIL, password));
  }

  /** Ouvre une session et rend son jeton de rafraîchissement. */
  protected String openSession() throws Exception {
    return refreshToken(mobileLogin(PASSWORD));
  }

  protected MvcResult refresh(String token) throws Exception {
    return postJson(MobileSessions.REFRESH, MobileSessions.tokenBody(token));
  }

  protected MvcResult logout(String token) throws Exception {
    return postJson(MobileSessions.LOGOUT, MobileSessions.tokenBody(token));
  }

  protected MvcResult resetPassword(String password) throws Exception {
    return resetWith(resetLink(), password);
  }

  /** Lien forgé sur le hachage en place. */
  protected static String resetLink() {
    return LinkTokenForge.reset(
        LinkTokenForge.SECRET, storedHash(EMAIL), EMAIL, CLOCK.instant().getEpochSecond() + 3600);
  }

  protected MvcResult resetWith(String link, String password) throws Exception {
    return postJson(
        "/api/auth/password-reset",
        "{\"token\":\"" + link + "\",\"password\":\"" + password + "\"}");
  }

  /** Jeton rendu par une connexion ou un renouvellement réussi. */
  protected static String refreshToken(MvcResult r) {
    assertThat(r.getResponse().getStatus()).as("statut ; corps = %s", body(r)).isEqualTo(200);
    return json(r).get("refreshToken").asString();
  }

  /** Le seul refus possible : même corps, mêmes en-têtes. */
  protected static void assertRefused(MvcResult r) {
    assertAuthError(r, "Invalid refresh token");
    assertThat(body(r)).isEqualTo("{\"code\":401,\"message\":\"Invalid refresh token\"}");
  }

  protected static long sessions() {
    return count("SELECT COUNT(*) FROM identity.refresh_session");
  }

  protected static long liveSessions() {
    return count("SELECT COUNT(*) FROM identity.refresh_session WHERE revoked_at IS NULL");
  }
}

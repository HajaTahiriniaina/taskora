package com.taskora.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.support.MobileSessionTestBase;
import com.taskora.identity.support.MobileSessions;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** SC-MOB-021, 024, 027 : aucun jeton de rafraîchissement dans un journal, même en DEBUG. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(
    properties = {
      "logging.level.com.taskora=TRACE",
      "logging.level.org.springframework.web=DEBUG",
      "logging.level.org.springframework.security=DEBUG",
      "logging.level.org.springframework.jdbc=DEBUG"
    })
class RefreshTokenDoesNotLeakIT extends MobileSessionTestBase {
  @Test
  @DisplayName("SC-MOB-021 ouverture, renouvellements, réutilisation, refus, déconnexion")
  void noLeak(CapturedOutput output) throws Exception {
    String first = openSession();
    String second = refreshToken(refresh(first));
    String third = refreshToken(refresh(second));
    final MvcResult reused = refresh(first);
    String fourth = openSession();
    logout(fourth);
    String truncated = third.substring(1);
    refresh(truncated);
    postJson(MobileSessions.REFRESH, MobileSessions.tokenBody(third) + "}");

    assertRefused(reused);
    assertThat(output.getAll()).as("SQL journalisé").contains("refresh_session");
    assertThat(output.getAll().lines().filter(l -> l.contains("WARN") && l.contains("réutilis")))
        .as("la réutilisation se voit dans le journal")
        .hasSize(1);
    List<String> secrets = new ArrayList<>(List.of(first, second, third, fourth, truncated));
    for (String secret : secrets) {
      assertThat(output.getAll()).doesNotContain(secret);
      assertThat(output.getAll()).doesNotContain(MobileSessions.sha256(secret));
    }
  }
}

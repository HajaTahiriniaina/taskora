package com.taskora.identity.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.IdentityServiceApplication;
import com.taskora.identity.support.AppArgs;
import com.taskora.identity.support.MariaDbContainerSupport;
import com.taskora.identity.support.MobileSessionTestBase;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationHook;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.TestPropertySource;

/** SC-MOB-028 : purge des sessions finies depuis 30 jours. */
@TestPropertySource(properties = "identity.session-purge.enabled=true")
class SessionPurgeIT extends MobileSessionTestBase {
  @Autowired SessionPurgeScheduler scheduler;

  @Test
  @DisplayName("SC-MOB-028 expirées ou révoquées depuis 30 jours : effacées ; les autres restent")
  void purge() throws Exception {
    String revoked = openSession();
    revoked = refreshToken(refresh(revoked));
    logout(revoked);
    CLOCK.advance(Duration.ofDays(1));
    final String recent = openSession();
    final String live = openSession();

    CLOCK.advance(Duration.ofDays(29));
    scheduler.purge();
    assertThat(sessions()).as("30 jours pile : gardée").isEqualTo(3);

    CLOCK.advance(Duration.ofSeconds(1));
    scheduler.purge();
    assertThat(sessions()).isEqualTo(2);
    assertThat(count("SELECT COUNT(*) FROM identity.refresh_token")).isEqualTo(2);

    String renewed = refreshToken(refresh(live));
    logout(recent);
    CLOCK.advance(Duration.ofDays(59));
    scheduler.purge();
    assertThat(sessions()).as("session encore vivante").isEqualTo(1);
    assertThat(refresh(renewed).getResponse().getStatus()).isEqualTo(200);

    CLOCK.advance(Duration.ofDays(90).plusSeconds(1));
    scheduler.purge();
    assertThat(sessions()).as("expirée depuis plus de 30 jours").isZero();
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-MOB-028 plus d'un lot, et une ligne tenue ailleurs : sautée, sans attente")
  void batchesAndLockedRow() throws Exception {
    int total = SessionPurgeScheduler.BATCH_SIZE * 2 + 1;
    try (Connection c = MariaDbContainerSupport.rootConnection();
        Statement s = c.createStatement()) {
      s.execute(
          "INSERT INTO identity.refresh_session"
              + " (user_id, password_fingerprint, current_token, started_at, ends_at)"
              + " SELECT 1, REPEAT('f', 64), SHA2(seq, 256), '2020-01-01', '2020-01-02'"
              + " FROM identity.seq_1_to_"
              + total);
      c.setAutoCommit(false);
      s.execute(
          "SELECT id FROM identity.refresh_session WHERE id ="
              + " (SELECT m FROM (SELECT MIN(id) AS m FROM identity.refresh_session) t) FOR UPDATE");
      scheduler.purge();
      c.rollback();
      c.setAutoCommit(true);
    }
    assertThat(sessions()).isEqualTo(1);

    scheduler.purge();
    assertThat(sessions()).isZero();
  }

  @Test
  @DisplayName("SC-MOB-028 mode commande : aucune purge planifiée, même demandée")
  void notInCommandMode() {
    List<String> args = AppArgs.base();
    args.add("--TASKORA_REGISTRATION=public");
    args.add("--identity.session-purge.enabled=true");
    args.add("--identity.legacy-import=verify");
    List<Integer> beans = new ArrayList<>();
    SpringApplicationHook hook =
        application ->
            new SpringApplicationRunListener() {
              @Override
              public void started(ConfigurableApplicationContext context, Duration timeTaken) {
                beans.add(context.getBeanNamesForType(SessionPurgeScheduler.class).length);
              }
            };
    AtomicReference<OptionalInt> exit = new AtomicReference<>();
    SpringApplication.withHook(
        hook,
        (Runnable) () -> exit.set(IdentityServiceApplication.launch(args.toArray(String[]::new))));

    assertThat(exit.get()).isPresent();
    assertThat(beans).containsExactly(0);
  }
}

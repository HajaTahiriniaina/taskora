package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.MariaDbContainerSupport;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * SC-PROD-108 : {@code PATCH /api/me} en même temps que {@code POST /api/auth/password-reset}. Le
 * test tient le verrou de la ligne du compte, attend que la première demande y soit bloquée, puis
 * la seconde, et le relâche : l'ordre des écritures est celui des demandes (InnoDB sert la file
 * dans l'ordre d'arrivée).
 */
class PasswordResetProfileRaceIT extends ApiTestBase {
  private static final String EMAIL = "camille@exemple.test";
  private static final String OLD = "ancienmdp1";
  private static final String BY_LINK = "parlelien123";
  private static final String BY_PROFILE = "parleprofil123";
  private static final String NEW_NAME = "Camille M.";
  private static final String RENAME = "{\"name\":\"" + NEW_NAME + "\"}";
  private static final String CHANGE_PASSWORD =
      "{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"" + BY_PROFILE + "\"}";

  private String session;

  @DynamicPropertySource
  static void secret(DynamicPropertyRegistry r) {
    r.add("SIGNUP_INVITE_SECRET", () -> LinkTokenForge.SECRET);
  }

  @BeforeEach
  void account() throws Exception {
    session = registeredToken("Camille", EMAIL, OLD);
  }

  @Test
  @DisplayName("SC-PROD-108 PATCH du nom puis reset : le nom et le nouveau mot de passe restent")
  void renameThenReset() throws Exception {
    Race race = race(rename(), reset());

    assertStatus(race.first(), 200);
    assertStatus(race.second(), 204);
    assertNameAndPassword(NEW_NAME, BY_LINK);
  }

  @Test
  @DisplayName("SC-PROD-108 reset puis PATCH du nom : le nom n'écrase pas le nouveau mot de passe")
  void resetThenRename() throws Exception {
    Race race = race(reset(), rename());

    assertStatus(race.first(), 204);
    assertStatus(race.second(), 200);
    assertNameAndPassword(NEW_NAME, BY_LINK);
  }

  @Test
  @DisplayName("SC-PROD-108 reset puis PATCH du mot de passe : l'ancien n'est plus le mot actuel")
  void resetThenPasswordChange() throws Exception {
    Race race = race(reset(), patch(CHANGE_PASSWORD));

    assertStatus(race.first(), 204);
    assertStatus(race.second(), 400);
    assertNameAndPassword("Camille", BY_LINK);
    assertThat(loginStatus(BY_PROFILE)).isEqualTo(401);
  }

  @Test
  @DisplayName("SC-PROD-108 PATCH du mot de passe puis reset : le lien est mort")
  void passwordChangeThenReset() throws Exception {
    Race race = race(patch(CHANGE_PASSWORD), reset());

    assertStatus(race.first(), 200);
    assertStatus(race.second(), 400);
    assertNameAndPassword("Camille", BY_PROFILE);
    assertThat(loginStatus(BY_LINK)).isEqualTo(401);
  }

  private Callable<MvcResult> rename() {
    return patch(RENAME);
  }

  private Callable<MvcResult> patch(String body) {
    return () -> patchMe(session, body);
  }

  /** Lien forgé sur le hachage en place avant la course. */
  private Callable<MvcResult> reset() {
    String token =
        LinkTokenForge.reset(
            LinkTokenForge.SECRET,
            storedHash(EMAIL),
            EMAIL,
            CLOCK.instant().getEpochSecond() + 3600);
    return () ->
        postJson(
            "/api/auth/password-reset",
            "{\"token\":\"" + token + "\",\"password\":\"" + BY_LINK + "\"}");
  }

  private record Race(MvcResult first, MvcResult second) {}

  private static Race race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<MvcResult> one;
      Future<MvcResult> two;
      try (Connection lock = MariaDbContainerSupport.rootConnection()) {
        lock.setAutoCommit(false);
        try {
          lockAccount(lock);
          one = pool.submit(first);
          awaitLockWaiters(lock, 1, one);
          two = pool.submit(second);
          awaitLockWaiters(lock, 2, two);
        } finally {
          lock.rollback();
        }
      }
      return new Race(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
  }

  private static void lockAccount(Connection lock) throws SQLException {
    try (PreparedStatement ps =
        lock.prepareStatement("SELECT id FROM identity.user_account WHERE email = ? FOR UPDATE")) {
      ps.setString(1, EMAIL);
      try (ResultSet rs = ps.executeQuery()) {
        assertThat(rs.next()).as("compte verrouillé").isTrue();
      }
    }
  }

  /**
   * Attend que {@code expected} transactions soient bloquées sur un verrou. InnoDB ne rafraîchit
   * cette vue que si elle n'a pas été lue depuis 100 ms, d'où l'intervalle entre deux lectures.
   */
  private static void awaitLockWaiters(Connection lock, int expected, Future<MvcResult> latest)
      throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    try (PreparedStatement ps =
        lock.prepareStatement(
            "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")) {
      while (System.nanoTime() < deadline) {
        // Attente avant chaque lecture, la première comprise : sinon la vue d'une course
        // précédente.
        TimeUnit.MILLISECONDS.sleep(150);
        try (ResultSet rs = ps.executeQuery()) {
          rs.next();
          if (rs.getInt(1) >= expected) {
            return;
          }
        }
        if (latest.isDone()) {
          fail(
              "demande terminée sans attendre le verrou du compte : "
                  + latest.get().getResponse().getStatus());
        }
      }
    }
    fail("aucune demande bloquée sur le verrou (attendu : " + expected + ")");
  }

  private static void assertStatus(MvcResult r, int status) {
    assertThat(r.getResponse().getStatus()).as("statut ; corps = %s", body(r)).isEqualTo(status);
  }

  private int loginStatus(String password) throws Exception {
    return login(EMAIL, password).getResponse().getStatus();
  }

  private void assertNameAndPassword(String name, String password) throws Exception {
    assertThat(loginStatus(OLD)).as("ancien mot de passe").isEqualTo(401);
    assertThat(loginStatus(password)).as("nouveau mot de passe").isEqualTo(200);
    Map<String, Object> identity =
        query("SELECT name, password_hash FROM identity.user_account WHERE email = ?", EMAIL)
            .getFirst();
    Map<String, Object> legacy =
        query("SELECT name, password FROM taskora.`user` WHERE email = ?", EMAIL).getFirst();
    assertThat(identity.get("name")).isEqualTo(name);
    assertThat(legacy.get("name")).isEqualTo(name);
    assertThat(legacy.get("password")).isEqualTo(identity.get("password_hash"));
  }
}

package com.taskora.identity.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Courses à l'ordre imposé : le test tient la ligne du compte, attend que chaque demande y soit
 * bloquée avant de lancer la suivante, puis la relâche (InnoDB sert la file dans l'ordre).
 */
public final class AccountLock {
  private AccountLock() {}

  /** Réponses des demandes, dans l'ordre où elles ont attendu le verrou. */
  @SafeVarargs
  public static List<MvcResult> inOrder(String email, Callable<MvcResult>... requests)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(requests.length);
    try {
      List<Future<MvcResult>> pending = new ArrayList<>();
      try (Connection lock = MariaDbContainerSupport.rootConnection()) {
        lock.setAutoCommit(false);
        try {
          try (PreparedStatement ps =
              lock.prepareStatement(
                  "SELECT id FROM identity.user_account WHERE email = ? FOR UPDATE")) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
              assertThat(rs.next()).as("compte verrouillé").isTrue();
            }
          }
          for (Callable<MvcResult> request : requests) {
            pending.add(pool.submit(request));
            awaitWaiters(lock, pending.size(), pending.getLast());
          }
        } finally {
          lock.rollback();
        }
      }
      List<MvcResult> results = new ArrayList<>();
      for (Future<MvcResult> request : pending) {
        results.add(request.get(60, TimeUnit.SECONDS));
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  /** InnoDB ne rafraîchit cette vue que si elle n'a pas été lue depuis 100 ms. */
  private static void awaitWaiters(Connection lock, int expected, Future<MvcResult> latest)
      throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    try (PreparedStatement ps =
        lock.prepareStatement(
            "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")) {
      while (System.nanoTime() < deadline) {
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
}

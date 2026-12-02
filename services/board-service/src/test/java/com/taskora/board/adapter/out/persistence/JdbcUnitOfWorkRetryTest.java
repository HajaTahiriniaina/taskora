package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * SC-CARD-002 / SC-CARD-032, B-ADR-14 point 16 (revue T2 boucle 4, M1) — classification des erreurs
 * rejouables de {@link JdbcUnitOfWork}, en particulier le doublon 1062 sur {@code
 * uniq_card_board_number}, et comportement observable (rejoue ou non) sans base de données.
 */
class JdbcUnitOfWorkRetryTest {
  private static final String CARD_KEY = "uniq_card_board_number";

  private static SQLException duplicate(String message) {
    return new SQLIntegrityConstraintViolationException(message, "23000", 1062);
  }

  private static SQLException cardNumberDuplicate() {
    return duplicate("Duplicate entry '2101-57' for key '" + CARD_KEY + "'");
  }

  /** Enveloppe de Spring pour une erreur SQL (traduction de {@code JdbcClient}). */
  private static DataAccessException wrapped(SQLException sql) {
    return new UncategorizedSQLException("StatementCallback", "INSERT INTO card ...", sql);
  }

  /** Gestionnaire sans base : chaque exécution ouvre et ferme une transaction factice. */
  private static PlatformTransactionManager noopManager() {
    return new PlatformTransactionManager() {
      @Override
      public TransactionStatus getTransaction(TransactionDefinition definition) {
        return new SimpleTransactionStatus();
      }

      @Override
      public void commit(TransactionStatus status) {}

      @Override
      public void rollback(TransactionStatus status) {}
    };
  }

  // ------------------------------------------------------------------ classification

  @Test
  @DisplayName("SC-CARD-032 (M1) — 1062 citant uniq_card_board_number : rejouable")
  void cardNumberDuplicateIsReplayable() {
    assertThat(JdbcUnitOfWork.isLockConflict(cardNumberDuplicate())).isTrue();
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (M1) — 1062 sur uniq_card_board_number enveloppé comme Spring l'enveloppe (UncategorizedSQLException, DuplicateKeyException) : rejouable")
  void wrappedCardNumberDuplicateIsReplayable() {
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(cardNumberDuplicate()))).isTrue();
    assertThat(
            JdbcUnitOfWork.isLockConflict(
                new DuplicateKeyException("PreparedStatementCallback", cardNumberDuplicate())))
        .isTrue();
    assertThat(
            JdbcUnitOfWork.isLockConflict(
                new RuntimeException(
                    "couche", new DuplicateKeyException("x", cardNumberDuplicate()))))
        .isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Duplicate entry '2101-7' for key 'uniq_board_member'",
        "Duplicate entry '2101-alice@example.test' for key 'uniq_board_invitation'",
        "Duplicate entry '2101-57' for key 'PRIMARY'"
      })
  @DisplayName(
      "SC-CARD-032 (M1) — 1062 sur une autre clé (adhésion, invitation, PRIMARY) : définitif")
  void otherDuplicateIsNotReplayable(String message) {
    assertThat(JdbcUnitOfWork.isLockConflict(duplicate(message))).isFalse();
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(duplicate(message)))).isFalse();
    assertThat(
            JdbcUnitOfWork.isLockConflict(
                new DuplicateKeyException("PreparedStatementCallback", duplicate(message))))
        .isFalse();
  }

  @Test
  @DisplayName("SC-CARD-032 (M1) — 1062 sans message (null ou vide) : définitif")
  void duplicateWithoutMessageIsNotReplayable() {
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(duplicate(null)))).isFalse();
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(duplicate("")))).isFalse();
    assertThat(JdbcUnitOfWork.isLockConflict(duplicate(null))).isFalse();
  }

  @Test
  @DisplayName("SC-CARD-032 (M1) — le nom de l'index sans code 1062 n'est pas rejouable")
  void indexNameWithoutDuplicateCodeIsNotReplayable() {
    SQLException other = new SQLException("cite " + CARD_KEY, "23000", 1452);
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(other))).isFalse();
  }

  @ParameterizedTest
  @ValueSource(ints = {1213, 1205, 1020})
  @DisplayName("SC-CARD-033 (M1) — 1213, 1205 et 1020 restent rejouables, avec ou sans message")
  void lockConflictsStayReplayable(int code) {
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(new SQLException("x", "HY000", code))))
        .isTrue();
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(new SQLException(null, "HY000", code))))
        .isTrue();
  }

  @Test
  @DisplayName("SC-CARD-033 (M1) — SQLSTATE 40001 reste rejouable ; une autre erreur ne l'est pas")
  void sqlStateSerializationFailureReplayable() {
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(new SQLException("x", "40001", 0)))).isTrue();
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(new SQLException("x", "42000", 1064))))
        .isFalse();
    assertThat(JdbcUnitOfWork.isLockConflict(new IllegalStateException("sans cause SQL")))
        .isFalse();
  }

  // ------------------------------------------------------------------ comportement observable

  @Test
  @DisplayName(
      "SC-CARD-032 (M1) — collision de numéro à la première exécution : le cas d'utilisation est rejoué et aboutit, métrique de reprise épuisée inchangée")
  void collisionIsReplayedOnce() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);

    String result =
        unit.inTransaction(() -> {
          if (runs.incrementAndGet() == 1) {
            throw wrapped(cardNumberDuplicate());
          }
          return "201";
        });

    assertThat(result).isEqualTo("201");
    assertThat(runs).hasValue(2);
    assertThat(exhausted).hasValue(0);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (M1) — collision persistante : quatre exécutions au total puis l'erreur et la métrique de reprise épuisée")
  void persistentCollisionExhaustsRetries() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);

    assertThatThrownBy(() ->
            unit.inTransaction(() -> {
              runs.incrementAndGet();
              throw wrapped(cardNumberDuplicate());
            }))
        .isInstanceOf(UncategorizedSQLException.class);

    assertThat(runs).hasValue(JdbcUnitOfWork.MAX_ATTEMPTS);
    assertThat(exhausted).hasValue(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (M1) — 1062 sur une autre clé : une seule exécution, erreur propagée telle quelle (409 de T1 intacts), aucune reprise comptée")
  void otherDuplicateIsNotReplayedAtAll() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);
    DataAccessException failure =
        new DuplicateKeyException(
            "PreparedStatementCallback",
            duplicate("Duplicate entry '2101-7' for key 'uniq_board_member'"));

    assertThatThrownBy(() ->
            unit.inTransaction(() -> {
              runs.incrementAndGet();
              throw failure;
            }))
        .isSameAs(failure);

    assertThat(runs).hasValue(1);
    assertThat(exhausted).hasValue(0);
  }

  @Test
  @DisplayName("SC-CARD-032 (M1) — 1062 sans message : une seule exécution")
  void duplicateWithoutMessageIsNotReplayedAtAll() {
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), () -> {});

    assertThatThrownBy(() ->
            unit.inTransaction(() -> {
              runs.incrementAndGet();
              throw wrapped(duplicate(null));
            }))
        .isInstanceOf(UncategorizedSQLException.class);

    assertThat(runs).hasValue(1);
  }

  @Test
  @DisplayName("SC-CARD-033 (M1) — un interblocage 1213 est toujours rejoué")
  void deadlockStillReplayed() {
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), () -> {});

    int value =
        unit.inTransaction(() -> {
          if (runs.incrementAndGet() == 1) {
            throw new TransientDataAccessResourceException(
                "deadlock", new SQLException("Deadlock found", "40001", 1213));
          }
          return 7;
        });

    assertThat(value).isEqualTo(7);
    assertThat(runs).hasValue(2);
  }
}

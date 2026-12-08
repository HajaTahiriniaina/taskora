package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * SC-CARD-045, B-ADR-15 point 4 (revue T3, mineur 1) — la reprise 1452 déclarée par {@code
 * FOREIGN_KEY} ne vaut que pour les deux clés étrangères prévues, recherchées dans le message comme
 * la reprise 1062 l'est pour {@code UNIQ_EC7B054ACC9A20443707B0} :
 *
 * <ul>
 *   <li>{@code FK_3693A12E33B92F39} : {@code card_label.label_id} (étiquette supprimée par Symfony)
 *       ;
 *   <li>{@code FK_EC7B05443707B0} : {@code custom_field_value.field_id} (champ supprimé).
 * </ul>
 *
 * Toute autre 1452 (assignés, carte, etc.) est définitive : ni rejeu inutile ni reprise épuisée
 * comptée dans {@code board_tx_retry_exhausted_total}. Noms tirés de {@code
 * backend/migrations/Version20261125070204.php}.
 */
class JdbcUnitOfWorkForeignKeyRetryTest {
  private static final Set<ExtraRetry> FOREIGN_KEY = EnumSet.of(ExtraRetry.FOREIGN_KEY);

  /** Message de MariaDB Connector/J pour une 1452 (préfixe de connexion compris). */
  private static String mariaDbMessage(String table, String constraint, String column, String ref) {
    return "(conn=42) Cannot add or update a child row: a foreign key constraint fails (`taskora`.`"
        + table
        + "`, CONSTRAINT `"
        + constraint
        + "` FOREIGN KEY (`"
        + column
        + "`) REFERENCES `"
        + ref
        + "` (`id`) ON DELETE CASCADE)";
  }

  private static final String LABEL_FK_MESSAGE =
      mariaDbMessage("card_label", "FK_3693A12E33B92F39", "label_id", "label");
  private static final String FIELD_FK_MESSAGE =
      mariaDbMessage("custom_field_value", "FK_EC7B05443707B0", "field_id", "custom_field");

  /** {@code card_assignee.user_id} : utilisateur disparu, non rejouable. */
  private static final String ASSIGNEE_USER_FK_MESSAGE =
      mariaDbMessage("card_assignee", "FK_C5AC328FA76ED395", "user_id", "user");

  private static SQLException foreignKey(String message) {
    return new SQLIntegrityConstraintViolationException(message, "23000", 1452);
  }

  /** Enveloppe de Spring pour une erreur SQL (traduction de {@code JdbcClient}). */
  private static DataAccessException wrapped(SQLException sql) {
    return new UncategorizedSQLException("PreparedStatementCallback", "INSERT INTO ...", sql);
  }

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

  @ParameterizedTest
  @ValueSource(strings = {"FK_3693A12E33B92F39", "FK_EC7B05443707B0"})
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 citant une clé prévue (card_label.label_id, custom_field_value.field_id), FOREIGN_KEY déclaré : rejouable, directe ou enveloppée")
  void plannedForeignKeyIsReplayable(String constraint) {
    String message = "FK_3693A12E33B92F39".equals(constraint) ? LABEL_FK_MESSAGE : FIELD_FK_MESSAGE;

    assertThat(JdbcUnitOfWork.isExtraRetry(foreignKey(message), FOREIGN_KEY)).isTrue();
    assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(foreignKey(message)), FOREIGN_KEY)).isTrue();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(
                new DataIntegrityViolationException("x", foreignKey(message)), FOREIGN_KEY))
        .isTrue();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(
                new RuntimeException("couche", wrapped(foreignKey(message))), FOREIGN_KEY))
        .isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "card_assignee|FK_C5AC328FA76ED395|user_id|user",
        "card_assignee|FK_C5AC328F4ACC9A20|card_id|card",
        "card_label|FK_3693A12E4ACC9A20|card_id|card",
        "custom_field_value|FK_EC7B054ACC9A20|card_id|card"
      })
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 citant une autre clé étrangère du schéma (assignés, carte de card_label ou de custom_field_value), FOREIGN_KEY déclaré : non rejouable")
  void otherForeignKeyIsNotReplayable(String spec) {
    String[] p = spec.split("\\|");
    String message = mariaDbMessage(p[0], p[1], p[2], p[3]);

    assertThat(JdbcUnitOfWork.isExtraRetry(foreignKey(message), FOREIGN_KEY)).isFalse();
    assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(foreignKey(message)), FOREIGN_KEY)).isFalse();
    assertThat(JdbcUnitOfWork.isLockConflict(wrapped(foreignKey(message)))).isFalse();
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 à message null ou vide, FOREIGN_KEY déclaré : non rejouable")
  void foreignKeyWithoutMessageIsNotReplayable() {
    assertThat(JdbcUnitOfWork.isExtraRetry(foreignKey(null), FOREIGN_KEY)).isFalse();
    assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(foreignKey(null)), FOREIGN_KEY)).isFalse();
    assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(foreignKey("")), FOREIGN_KEY)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 citant une clé prévue sans FOREIGN_KEY déclaré (aucune reprise ou seulement CUSTOM_VALUE_DUPLICATE) : non rejouable")
  void plannedForeignKeyWithoutDeclarationIsNotReplayable() {
    for (String message : new String[] {LABEL_FK_MESSAGE, FIELD_FK_MESSAGE}) {
      assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(foreignKey(message)), Set.of())).isFalse();
      assertThat(
              JdbcUnitOfWork.isExtraRetry(
                  wrapped(foreignKey(message)), EnumSet.of(ExtraRetry.CUSTOM_VALUE_DUPLICATE)))
          .isFalse();
      assertThat(JdbcUnitOfWork.isLockConflict(wrapped(foreignKey(message)))).isFalse();
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — le nom d'une clé prévue sous un autre code que 1452 n'est pas rejouable")
  void plannedConstraintNameWithOtherCodeIsNotReplayable() {
    SQLException other = new SQLException(LABEL_FK_MESSAGE, "23000", 1451);
    assertThat(JdbcUnitOfWork.isExtraRetry(wrapped(other), FOREIGN_KEY)).isFalse();
  }

  // ------------------------------------------------------------------ comportement observable

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 sur card_label.label_id à la première exécution : rejouée puis aboutit, aucune reprise épuisée")
  void plannedForeignKeyIsReplayedOnce() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);

    String result =
        unit.inTransaction(
            FOREIGN_KEY,
            () -> {
              if (runs.incrementAndGet() == 1) {
                throw new DataIntegrityViolationException("x", foreignKey(LABEL_FK_MESSAGE));
              }
              return "ok";
            });

    assertThat(result).isEqualTo("ok");
    assertThat(runs).hasValue(2);
    assertThat(exhausted).hasValue(0);
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 sur card_assignee.user_id, FOREIGN_KEY déclaré : une seule exécution, erreur propagée telle quelle, board_tx_retry_exhausted_total inchangé")
  void otherForeignKeyIsNotReplayedAtAll() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);
    DataAccessException failure =
        new DataIntegrityViolationException("x", foreignKey(ASSIGNEE_USER_FK_MESSAGE));

    assertThatThrownBy(() ->
            unit.inTransaction(
                FOREIGN_KEY,
                () -> {
                  runs.incrementAndGet();
                  throw failure;
                }))
        .isSameAs(failure);

    assertThat(runs).hasValue(1);
    assertThat(exhausted).hasValue(0);
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 à message null, FOREIGN_KEY déclaré : une seule exécution")
  void foreignKeyWithoutMessageIsNotReplayedAtAll() {
    AtomicInteger exhausted = new AtomicInteger();
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), exhausted::incrementAndGet);

    assertThatThrownBy(() ->
            unit.inTransaction(
                FOREIGN_KEY,
                () -> {
                  runs.incrementAndGet();
                  throw wrapped(foreignKey(null));
                }))
        .isInstanceOf(UncategorizedSQLException.class);

    assertThat(runs).hasValue(1);
    assertThat(exhausted).hasValue(0);
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 1) — 1452 sur custom_field_value.field_id sans FOREIGN_KEY déclaré : une seule exécution")
  void plannedForeignKeyWithoutDeclarationIsNotReplayedAtAll() {
    AtomicInteger runs = new AtomicInteger();
    JdbcUnitOfWork unit = new JdbcUnitOfWork(noopManager(), () -> {});

    assertThatThrownBy(() ->
            unit.inTransaction(() -> {
              runs.incrementAndGet();
              throw wrapped(foreignKey(FIELD_FK_MESSAGE));
            }))
        .isInstanceOf(UncategorizedSQLException.class);

    assertThat(runs).hasValue(1);
  }
}

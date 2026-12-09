package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.UncategorizedSQLException;

/**
 * SC-COMMENT-013 (mineur 4, revue T4 boucle 2) — avec le jeu de reprises de {@code addComment}
 * ({@code EnumSet.of(ATTACHMENT_STORAGE_KEY_DUPLICATE)}, B-ADR-16 point 4), seule la 1062 sur
 * {@code UNIQ_795FD9BB111795A5} est rejouable ; aucune 1452 ne l'est (auteur, clés de T3
 * comprises).
 */
class JdbcUnitOfWorkAddCommentRetryTest {
  private static final Set<ExtraRetry> ADD_COMMENT =
      EnumSet.of(ExtraRetry.ATTACHMENT_STORAGE_KEY_DUPLICATE);

  private static SQLException duplicate(String index) {
    return new SQLIntegrityConstraintViolationException(
        "(conn=42) Duplicate entry 't4-secret-cle' for key '" + index + "'", "23000", 1062);
  }

  private static SQLException foreignKey(String table, String constraint, String column) {
    return new SQLIntegrityConstraintViolationException(
        "(conn=42) Cannot add or update a child row: a foreign key constraint fails (`taskora`.`"
            + table
            + "`, CONSTRAINT `"
            + constraint
            + "` FOREIGN KEY (`"
            + column
            + "`) REFERENCES `x` (`id`))",
        "23000",
        1452);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 (m4) — 1062 sur UNIQ_795FD9BB111795A5 : rejouable, directe ou enveloppée")
  void storageKeyDuplicateIsReplayable() {
    SQLException sql = duplicate("UNIQ_795FD9BB111795A5");

    assertThat(JdbcUnitOfWork.isExtraRetry(sql, ADD_COMMENT)).isTrue();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(
                new UncategorizedSQLException("PreparedStatementCallback", "INSERT", sql),
                ADD_COMMENT))
        .isTrue();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(new DataIntegrityViolationException("x", sql), ADD_COMMENT))
        .isTrue();
    assertThat(JdbcUnitOfWork.ATTACHMENT_KEY_INDEX).isEqualTo("UNIQ_795FD9BB111795A5");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "uniq_card_board_number",
        "UNIQ_EC7B054ACC9A20443707B0",
        "UNIQ_795FD9BB111795A6",
        "PRIMARY"
      })
  @DisplayName("SC-COMMENT-013 (m4) — 1062 sur un autre index : non rejouable")
  void otherDuplicateIsNotReplayable(String index) {
    assertThat(JdbcUnitOfWork.isExtraRetry(duplicate(index), ADD_COMMENT)).isFalse();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(
                new DataIntegrityViolationException("x", duplicate(index)), ADD_COMMENT))
        .isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "comment|FK_9474526CF675F31B|author_id",
        "card_label|FK_3693A12E33B92F39|label_id",
        "custom_field_value|FK_EC7B05443707B0|field_id",
        "attachment|FK_795FD9BB4ACC9A20|card_id",
        "attachment|FK_795FD9BBF8697D13|comment_id"
      })
  @DisplayName(
      "SC-COMMENT-013 (m4) — toute 1452 (auteur FK_9474526CF675F31B, clés de T3, carte, commentaire) : non rejouable")
  void anyForeignKeyIsNotReplayable(String spec) {
    String[] p = spec.split("\\|");
    SQLException sql = foreignKey(p[0], p[1], p[2]);

    assertThat(JdbcUnitOfWork.isExtraRetry(sql, ADD_COMMENT)).isFalse();
    assertThat(
            JdbcUnitOfWork.isExtraRetry(
                new UncategorizedSQLException("PreparedStatementCallback", "INSERT", sql),
                ADD_COMMENT))
        .isFalse();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 (m4) — le nom de l'index de clé de stockage sous un autre code que 1062 : non rejouable")
  void storageKeyNameUnderOtherCodeIsNotReplayable() {
    SQLException other =
        new SQLException(duplicate("UNIQ_795FD9BB111795A5").getMessage(), "23000", 1452);

    assertThat(JdbcUnitOfWork.isExtraRetry(other, ADD_COMMENT)).isFalse();
  }
}

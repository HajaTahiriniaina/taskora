package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * SC-CARD-002 / SC-CARD-032, B-ADR-14 point 16 (revue T2 boucle 4, M1) — collision réelle sur
 * {@code uniq_card_board_number}. Déterministe : un espion de la {@code DataSource} détecte le
 * premier {@code INSERT INTO card} de board-service et, juste avant qu'il parte, insère par une
 * autre session (clés étrangères désactivées pour cette session : une écriture de Symfony, qui ne
 * prend pas le verrou de {@code board}) une carte portant le numéro que board-service va prendre.
 * La première tentative heurte l'index (1062) ; le cas d'utilisation est rejoué et prend un numéro
 * libre. {@code card_seq} est mis en retard au départ.
 */
@Import(CardNumberCollisionRetryIT.Spy.class)
class CardNumberCollisionRetryIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final int LIST = T2Fixture.LIST_TODO;
  private static final int OTHER_LIST = T2Fixture.LIST_FILTERS;

  private static final AtomicBoolean ARMED = new AtomicBoolean();
  private static final AtomicInteger INSERT_ATTEMPTS = new AtomicInteger();
  private static final AtomicInteger COLLIDING_NUMBER = new AtomicInteger();

  @BeforeEach
  void resetSpy() {
    INSERT_ATTEMPTS.set(0);
    COLLIDING_NUMBER.set(0);
    ARMED.set(false);
  }

  @Test
  @DisplayName(
      "SC-CARD-002 / SC-CARD-032 (M1) — numéro pris par une écriture concurrente entre MAX(number) et l'INSERT : 1062 sur uniq_card_board_number, reprise, 201 avec un numéro libre, reprise épuisée inchangée")
  void realCollisionIsReplayed() {
    int highest = Collections.max(T2Sql.cardNumbers(BOARD));
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET card_seq = ? WHERE id = ?", highest - 5, BOARD);
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    ARMED.set(true);

    Response created = t2.createCardTitled(owner(), LIST, "Collision de numéro");

    assertStatus(created, 201);
    assertThat(COLLIDING_NUMBER.get())
        .as("la collision a bien été provoquée (numéro pris juste avant l'INSERT)")
        .isEqualTo(highest + 1);
    assertThat(INSERT_ATTEMPTS.get())
        .as("première tentative en échec, seconde réussie : deux INSERT INTO card")
        .isEqualTo(2);
    int number = json(created).get("number").asInt();
    assertThat(number).as("numéro libre, après le numéro pris").isEqualTo(highest + 2);
    List<Integer> numbers = T2Sql.cardNumbers(BOARD);
    assertThat(numbers).as("numéros du tableau distincts").doesNotHaveDuplicates();
    assertThat(numbers).contains(highest + 1, highest + 2);
    assertThat(T2Sql.cardSeq(BOARD)).as("card_seq rattrapé").isEqualTo(number);
    assertThat(LotAPositions.retryExhausted(context))
        .as("board_tx_retry_exhausted_total inchangé")
        .isEqualTo(exhaustedBefore);
  }

  /** Enveloppe la {@code DataSource} d'un espion. */
  @TestConfiguration(proxyBeanMethods = false)
  static class Spy {
    @Bean
    static BeanPostProcessor collidingDataSource() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof DataSource ds)) {
            return bean;
          }
          QueryExecutionListener listener =
              new QueryExecutionListener() {
                @Override
                public void beforeQuery(ExecutionInfo info, List<QueryInfo> queries) {
                  for (QueryInfo q : queries) {
                    String sql =
                        q.getQuery().strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
                    if (sql.startsWith("insert into card ")) {
                      INSERT_ATTEMPTS.incrementAndGet();
                      if (ARMED.compareAndSet(true, false)) {
                        collide();
                      }
                    }
                  }
                }

                @Override
                public void afterQuery(ExecutionInfo info, List<QueryInfo> queries) {
                  // rien
                }
              };
          return ProxyDataSourceBuilder.create(ds)
              .name("board-collision")
              .listener(listener)
              .build();
        }
      };
    }

    /** Carte de numéro MAX+1 insérée et validée par une autre session, sans contrôle de clés. */
    private static void collide() {
      try (Connection c = BoardDatabase.rootConnection();
          Statement s = c.createStatement()) {
        s.execute("SET FOREIGN_KEY_CHECKS = 0");
        int next;
        try (PreparedStatement max =
            c.prepareStatement("SELECT MAX(number) FROM taskora.card WHERE board_id = ?")) {
          max.setInt(1, BOARD);
          try (ResultSet rs = max.executeQuery()) {
            rs.next();
            next = rs.getInt(1) + 1;
          }
        }
        try (PreparedStatement insert =
            c.prepareStatement(
                "INSERT INTO taskora.card (title, position, completed, priority, created_at,"
                    + " list_id, created_by_id, number, board_id)"
                    + " VALUES ('Écriture concurrente', 900, 0, 'none', NOW(), ?, NULL, ?, ?)")) {
          insert.setInt(1, OTHER_LIST);
          insert.setInt(2, next);
          insert.setInt(3, BOARD);
          insert.executeUpdate();
        }
        COLLIDING_NUMBER.set(next);
      } catch (SQLException e) {
        throw new IllegalStateException("collision de test impossible : " + e.getMessage(), e);
      }
    }
  }
}

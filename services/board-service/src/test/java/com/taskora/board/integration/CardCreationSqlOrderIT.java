package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * SC-CARD-002 / SC-CARD-032, B-ADR-14 points 13 et 16 (revue T2 boucle 3, m7 et B8) — ordre des
 * instructions SQL de la transaction de création de carte, relevé dans le journal des requêtes
 * ({@link SqlCounter#journal()}, marqueurs de transaction compris) :
 *
 * <ol>
 *   <li>la première instruction de la transaction est {@code UPDATE board SET card_seq =
 *       LAST_INSERT_ID(…)} (verrou de la ligne {@code board} avant tout) ;
 *   <li>aucune lecture cohérente (sans {@code FOR UPDATE} ni {@code LOCK IN SHARE MODE}) avant la
 *       lecture de {@code MAX(number)} : elle ouvre l'instantané de lecture, qui rend les lectures
 *       verrouillantes suivantes sensibles à l'erreur 1020 ;
 *   <li>la lecture de {@code MAX(number)} vient <b>après</b> les verrous {@code board_list} ({@code
 *       FOR UPDATE}) et {@code card} ({@code LOCK IN SHARE MODE}), avant l'{@code INSERT}.
 * </ol>
 *
 * Ne dépend ni des noms de méthodes ni des classes : seulement du SQL émis.
 */
@Import(SqlCounter.class)
class CardCreationSqlOrderIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final int LIST = T2Fixture.LIST_TODO;

  /** Instructions de la transaction qui contient l'{@code INSERT INTO card}, marqueurs exclus. */
  private static List<String> creationTransaction(List<String> journal) {
    int insert = -1;
    for (int i = 0; i < journal.size(); i++) {
      if (normalized(journal.get(i)).startsWith("insert into card ")) {
        insert = i;
      }
    }
    assertThat(insert).as("INSERT INTO card dans le journal : %s", brief(journal)).isNotNegative();
    int begin = insert;
    while (begin >= 0 && !SqlCounter.BEGIN.equals(journal.get(begin))) {
      begin--;
    }
    assertThat(begin)
        .as("début de transaction avant l'INSERT : %s", brief(journal))
        .isNotNegative();
    List<String> tx = new ArrayList<>();
    for (int i = begin + 1; i < journal.size(); i++) {
      String s = journal.get(i);
      if (SqlCounter.COMMIT.equals(s) || SqlCounter.ROLLBACK.equals(s)) {
        break;
      }
      tx.add(s);
    }
    return tx;
  }

  /** Début de chaque instruction (80 caractères), pour des messages lisibles. */
  private static List<String> brief(List<String> statements) {
    return statements.stream()
        .map(s -> s.strip().replaceAll("\\s+", " "))
        .map(s -> s.length() > 80 ? s.substring(0, 80) + "…" : s)
        .toList();
  }

  private static String normalized(String sql) {
    return sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
  }

  private static boolean lockingRead(String sql) {
    String s = normalized(sql);
    return s.contains(" for update") || s.contains("lock in share mode");
  }

  private static boolean isMaxRead(String sql) {
    String s = normalized(sql);
    return s.startsWith("select") && s.contains("max(number)");
  }

  private static boolean isListLock(String sql) {
    String s = normalized(sql);
    return s.startsWith("select") && s.contains("from board_list") && s.contains(" for update");
  }

  private static boolean isCardCountLock(String sql) {
    String s = normalized(sql);
    return s.startsWith("select")
        && s.contains("from card")
        && s.contains("lock in share mode")
        && !isMaxRead(sql);
  }

  private void assertOrder(List<String> tx) {
    String what = "transaction de création : " + brief(tx);
    assertThat(tx).as(what).isNotEmpty();
    assertThat(normalized(tx.getFirst()))
        .as("première instruction : verrou de la ligne board par l'incrément (%s)", what)
        .startsWith("update board set card_seq = last_insert_id(");

    int max = -1;
    int listLock = -1;
    int cardLock = -1;
    int insert = -1;
    for (int i = 0; i < tx.size(); i++) {
      if (isMaxRead(tx.get(i)) && max < 0) {
        max = i;
      } else if (isListLock(tx.get(i)) && listLock < 0) {
        listLock = i;
      } else if (isCardCountLock(tx.get(i)) && cardLock < 0) {
        cardLock = i;
      } else if (normalized(tx.get(i)).startsWith("insert into card ")) {
        insert = i;
      }
    }
    assertThat(listLock).as("verrou FOR UPDATE de board_list présent (%s)", what).isNotNegative();
    assertThat(cardLock).as("décompte verrouillé des cartes présent (%s)", what).isNotNegative();
    assertThat(max).as("lecture de MAX(number) présente (%s)", what).isNotNegative();
    assertThat(insert).as("INSERT INTO card présent (%s)", what).isNotNegative();
    assertThat(max)
        .as("MAX(number) lu après le verrou de board_list (%s)", what)
        .isGreaterThan(listLock);
    assertThat(max)
        .as("MAX(number) lu après le décompte verrouillé des cartes (%s)", what)
        .isGreaterThan(cardLock);
    assertThat(max).as("MAX(number) lu avant l'INSERT (%s)", what).isLessThan(insert);

    for (int i = 0; i < max; i++) {
      String s = normalized(tx.get(i));
      if (s.startsWith("select")
          && !lockingRead(tx.get(i))
          && !"select last_insert_id()".equals(s)) {
        throw new AssertionError(
            "lecture cohérente (instantané) avant MAX(number) : « " + tx.get(i) + " » ; " + what);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-002 / SC-CARD-032 (m7, B8) — création : l'UPDATE de card_seq est la première instruction, MAX(number) est lu après les verrous board_list et card, aucune lecture cohérente avant")
  void incrementFirstMaxReadAfterLocks() {
    SqlCounter.reset();
    Response created = t2.createCardTitled(owner(), LIST, "Ordre SQL");
    assertStatus(created, 201);

    assertOrder(creationTransaction(SqlCounter.journal()));
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (m7, B8) — même ordre quand card_seq est en retard sur le plus grand numéro (réparation de card_seq après la lecture de MAX)")
  void sameOrderWhenSeqIsBehind() {
    int highest = Collections.max(T2Sql.cardNumbers(BOARD));
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET card_seq = ? WHERE id = ?", highest - 5, BOARD);
    SqlCounter.reset();
    Response created = t2.createCardTitled(owner(), LIST, "Ordre SQL, séquence en retard");
    assertStatus(created, 201);

    List<String> tx = creationTransaction(SqlCounter.journal());
    assertOrder(tx);
    long increments =
        tx.stream().filter(s -> normalized(s).startsWith("update board set card_seq")).count();
    assertThat(increments)
        .as("réparation : un second UPDATE de card_seq après la lecture de MAX (%s)", brief(tx))
        .isEqualTo(2);
    int max = -1;
    for (int i = 0; i < tx.size(); i++) {
      if (isMaxRead(tx.get(i))) {
        max = i;
      }
    }
    int second = -1;
    for (int i = tx.size() - 1; i > 0; i--) {
      if (normalized(tx.get(i)).startsWith("update board set card_seq")) {
        second = i;
        break;
      }
    }
    assertThat(second)
        .as("la réparation vient après la lecture de MAX (%s)", brief(tx))
        .isGreaterThan(max);
  }
}

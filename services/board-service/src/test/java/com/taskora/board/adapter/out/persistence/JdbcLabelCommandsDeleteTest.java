package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskora.board.domain.model.LabelId;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SC-CARD-011 / SC-CARD-045, B-ADR-15 point 4 (revue T3, mineur 2) — la suppression d'une étiquette
 * retire d'abord explicitement ses liens ({@code DELETE FROM card_label WHERE label_id = ?}), puis
 * l'étiquette ({@code DELETE FROM label}), sans dépendre de la cascade InnoDB de {@code
 * FK_3693A12E33B92F39}.
 *
 * <p>Relevé au niveau JDBC (connexion simulée) : seul le SQL émis et ses paramètres comptent, pas
 * la manière dont l'adapter appelle {@link JdbcClient}. Le schéma partagé des tests d'intégration
 * n'est pas touché.
 */
class JdbcLabelCommandsDeleteTest {
  private static final int LABEL = 4217;

  /** Instruction préparée exécutée et paramètres liés, dans l'ordre. */
  private record Executed(String sql, List<Object> params) {}

  private final List<Executed> executed = new ArrayList<>();

  private DataSource recordingDataSource() throws SQLException {
    DataSource ds = mock(DataSource.class);
    Connection con = mock(Connection.class);
    when(ds.getConnection()).thenReturn(con);
    Answer<PreparedStatement> prepare = inv -> statement(inv.getArgument(0));
    when(con.prepareStatement(anyString())).thenAnswer(prepare);
    when(con.prepareStatement(anyString(), anyInt())).thenAnswer(prepare);
    when(con.prepareStatement(anyString(), any(int[].class))).thenAnswer(prepare);
    when(con.prepareStatement(anyString(), any(String[].class))).thenAnswer(prepare);
    when(con.prepareStatement(anyString(), anyInt(), anyInt())).thenAnswer(prepare);
    return ds;
  }

  private PreparedStatement statement(String sql) throws SQLException {
    PreparedStatement ps = mock(PreparedStatement.class);
    List<Object> params = new ArrayList<>();
    Answer<Void> bind =
        inv -> {
          int index = inv.getArgument(0);
          while (params.size() < index) {
            params.add(null);
          }
          params.set(index - 1, inv.getArgument(1));
          return null;
        };
    doAnswer(bind).when(ps).setObject(anyInt(), any());
    doAnswer(bind).when(ps).setObject(anyInt(), any(), anyInt());
    doAnswer(bind).when(ps).setInt(anyInt(), anyInt());
    doAnswer(bind).when(ps).setLong(anyInt(), anyLong());
    Answer<Integer> run =
        inv -> {
          executed.add(new Executed(sql, List.copyOf(params)));
          return 1;
        };
    when(ps.executeUpdate()).thenAnswer(run);
    when(ps.executeLargeUpdate()).thenAnswer(inv -> (long) (int) run.answer(inv));
    when(ps.execute())
        .thenAnswer(inv -> {
          run.answer(inv);
          return false;
        });
    return ps;
  }

  private static String normalized(String sql) {
    return sql.strip()
        .replace("`", "")
        .replaceAll("\\s+", " ")
        .replaceAll("\\s*=\\s*", " = ")
        .toLowerCase(Locale.ROOT);
  }

  private static boolean isLinkDelete(Executed e) {
    String s = normalized(e.sql());
    return s.startsWith("delete from card_label ") && s.contains("where label_id = ?");
  }

  private static boolean isLabelDelete(Executed e) {
    String s = normalized(e.sql());
    return s.startsWith("delete from label ") && s.contains("where id = ?");
  }

  private static boolean boundToLabel(Executed e) {
    return e.params().size() == 1 && ((Number) e.params().getFirst()).intValue() == LABEL;
  }

  @Test
  @DisplayName(
      "SC-CARD-045 (mineur 2) — suppression d'étiquette : DELETE FROM card_label WHERE label_id = ? puis DELETE FROM label, tous deux liés à l'identifiant de l'étiquette")
  void deleteRemovesLinksExplicitlyBeforeLabel() throws SQLException {
    JdbcLabelCommands commands = new JdbcLabelCommands(JdbcClient.create(recordingDataSource()));

    commands.delete(new LabelId(LABEL));

    List<String> sql = executed.stream().map(e -> normalized(e.sql())).toList();
    int links = -1;
    int label = -1;
    for (int i = 0; i < executed.size(); i++) {
      if (isLinkDelete(executed.get(i)) && links < 0) {
        links = i;
      } else if (isLabelDelete(executed.get(i)) && label < 0) {
        label = i;
      }
    }
    assertThat(links)
        .as("DELETE explicite de card_label (B-ADR-15 point 4) parmi %s", sql)
        .isNotNegative();
    assertThat(label).as("DELETE FROM label parmi %s", sql).isNotNegative();
    assertThat(links)
        .as("liens retirés avant l'étiquette (ordre des verrous enfants) : %s", sql)
        .isLessThan(label);
    assertThat(executed.get(links))
        .as("DELETE de card_label lié à l'étiquette %d : %s", LABEL, executed.get(links))
        .matches(JdbcLabelCommandsDeleteTest::boundToLabel);
    assertThat(executed.get(label))
        .as("DELETE de label lié à l'étiquette %d : %s", LABEL, executed.get(label))
        .matches(JdbcLabelCommandsDeleteTest::boundToLabel);
    assertThat(sql)
        .as("aucune autre écriture que les deux DELETE")
        .allMatch(
            s -> s.startsWith("delete from card_label ") || s.startsWith("delete from label "))
        .hasSize(2);
  }
}

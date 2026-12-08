package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.in.LabelView;
import com.taskora.board.application.port.out.LabelCommandPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.LabelId;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Écritures sur {@code label} (DML seulement, valeurs liées). La suppression retire d'abord
 * explicitement les liens {@code card_label} de l'étiquette, puis l'étiquette (B-ADR-15 point 4),
 * sans dépendre de la cascade InnoDB de {@code card_label.label_id}.
 */
public class JdbcLabelCommands implements LabelCommandPort {
  private final JdbcClient jdbc;

  public JdbcLabelCommands(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public LabelId insert(BoardId board, String name, String color) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql("INSERT INTO label (name, color, board_id) VALUES (?, ?, ?)")
        .param(name)
        .param(color)
        .param(board.value())
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant d'étiquette non renvoyé");
    }
    return new LabelId(key.intValue());
  }

  @Override
  public Optional<LabelView> lock(LabelId label) {
    return jdbc.sql("SELECT id, name, color FROM label WHERE id = ? FOR UPDATE")
        .param(label.value())
        .query((rs, n) ->
            new LabelView(rs.getInt("id"), SqlRows.text(rs, "name"), SqlRows.text(rs, "color")))
        .optional();
  }

  @Override
  public void update(LabelId label, String name, String color) {
    jdbc.sql("UPDATE label SET name = ?, color = ? WHERE id = ?")
        .param(name)
        .param(color)
        .param(label.value())
        .update();
  }

  @Override
  public void delete(LabelId label) {
    jdbc.sql("DELETE FROM card_label WHERE label_id = ?").param(label.value()).update();
    jdbc.sql("DELETE FROM label WHERE id = ?").param(label.value()).update();
  }
}

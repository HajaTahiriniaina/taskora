package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.in.CustomFieldView;
import com.taskora.board.application.port.out.CustomFieldCommandPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CustomFieldId;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Écritures sur {@code custom_field} (DML seulement, valeurs liées). La suppression s'appuie sur la
 * cascade de {@code custom_field_value}.
 */
public class JdbcCustomFieldCommands implements CustomFieldCommandPort {
  private static final String COLUMNS = "id, name, type, options, show_on_card, position";

  private final JdbcClient jdbc;

  public JdbcCustomFieldCommands(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean lockBoard(BoardId board) {
    return jdbc.sql("SELECT id FROM board WHERE id = ? FOR UPDATE")
        .param(board.value())
        .query((rs, n) -> rs.getInt("id"))
        .optional()
        .isPresent();
  }

  // Invariant (E25) : le verrou board (lockBoard, FOR UPDATE) est pris avant cette lecture,
  // qui doit rester la première lecture cohérente (non verrouillante) de la transaction : en
  // REPEATABLE READ, l'instantané naît à la première lecture cohérente, donc ici après le verrou,
  // et voit la dernière position validée par l'écrivain précédent. Toute lecture non verrouillante
  // ajoutée avant (dans le cas d'utilisation ou un adapter) fige un instantané antérieur au verrou
  // et casse l'invariant. Pas de FOR UPDATE ici (verrous de gap face aux écritures Symfony, ordre
  // des verrous modifié). Preuve : CustomFieldConcurrencyIT.
  @Override
  public OptionalInt maxPosition(BoardId board) {
    return jdbc.sql(
            "SELECT position FROM custom_field WHERE board_id = ? ORDER BY position DESC LIMIT 1")
        .param(board.value())
        .query((rs, n) -> rs.getInt("position"))
        .optional()
        .map(OptionalInt::of)
        .orElse(OptionalInt.empty());
  }

  @Override
  public CustomFieldId insert(BoardId board, CustomFieldView field) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO custom_field (name, type, options, show_on_card, position, board_id)"
                + " VALUES (?, ?, ?, ?, ?, ?)")
        .param(field.name())
        .param(field.type())
        .param(field.optionsJson())
        .param(field.showOnCard() ? 1 : 0)
        .param(field.position())
        .param(board.value())
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant de champ non renvoyé");
    }
    return new CustomFieldId(key.intValue());
  }

  @Override
  public Optional<CustomFieldView> lock(CustomFieldId field) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM custom_field WHERE id = ? FOR UPDATE")
        .param(field.value())
        .query((rs, n) ->
            new CustomFieldView(
                rs.getInt("id"),
                SqlRows.text(rs, "name"),
                SqlRows.text(rs, "type"),
                SqlRows.text(rs, "options"),
                rs.getBoolean("show_on_card"),
                rs.getInt("position")))
        .optional();
  }

  @Override
  public void update(CustomFieldView field) {
    jdbc.sql("UPDATE custom_field SET name = ?, options = ?, show_on_card = ? WHERE id = ?")
        .param(field.name())
        .param(field.optionsJson())
        .param(field.showOnCard() ? 1 : 0)
        .param(field.id())
        .update();
  }

  @Override
  public void delete(CustomFieldId field) {
    jdbc.sql("DELETE FROM custom_field WHERE id = ?").param(field.value()).update();
  }
}

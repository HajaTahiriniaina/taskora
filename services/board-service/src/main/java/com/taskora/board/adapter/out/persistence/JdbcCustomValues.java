package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CustomValuePort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.CustomFieldOptions;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Champs et valeurs de {@code custom_field_value} (DML seulement, valeurs liées). Le champ est relu
 * à chaque appel (aucun cache) ; ses options sont lues comme {@code array_column($options, 'label',
 * 'id')} : seules les options objets dont l'{@code id} est une chaîne comptent.
 */
public class JdbcCustomValues implements CustomValuePort {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String FIELD =
      "SELECT id, board_id, name, type, options FROM custom_field WHERE id = ?";

  private final JdbcClient jdbc;

  public JdbcCustomValues(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<FieldDefinition> field(CustomFieldId field) {
    return jdbc.sql(FIELD).param(field.value()).query((rs, n) -> definition(rs)).optional();
  }

  @Override
  public boolean lockCard(CardId card) {
    return jdbc.sql("SELECT id FROM card WHERE id = ? FOR UPDATE")
        .param(card.value())
        .query((rs, n) -> rs.getInt("id"))
        .optional()
        .isPresent();
  }

  @Override
  public Optional<FieldDefinition> lockField(CustomFieldId field) {
    return jdbc.sql(FIELD + " LOCK IN SHARE MODE")
        .param(field.value())
        .query((rs, n) -> definition(rs))
        .optional();
  }

  @Override
  public Optional<StoredValue> lockValue(CardId card, CustomFieldId field) {
    return jdbc.sql(
            "SELECT value FROM custom_field_value WHERE card_id = ? AND field_id = ? FOR UPDATE")
        .param(card.value())
        .param(field.value())
        .query((rs, n) -> new StoredValue(rs.getString("value")))
        .optional();
  }

  @Override
  public void insert(CardId card, CustomFieldId field, String json) {
    jdbc.sql("INSERT INTO custom_field_value (value, card_id, field_id) VALUES (?, ?, ?)")
        .param(json)
        .param(card.value())
        .param(field.value())
        .update();
  }

  @Override
  public void update(CardId card, CustomFieldId field, String json) {
    jdbc.sql("UPDATE custom_field_value SET value = ? WHERE card_id = ? AND field_id = ?")
        .param(json)
        .param(card.value())
        .param(field.value())
        .update();
  }

  @Override
  public void delete(CardId card, CustomFieldId field) {
    jdbc.sql("DELETE FROM custom_field_value WHERE card_id = ? AND field_id = ?")
        .param(card.value())
        .param(field.value())
        .update();
  }

  private static FieldDefinition definition(ResultSet rs) throws SQLException {
    return new FieldDefinition(
        new CustomFieldId(rs.getInt("id")),
        new BoardId(rs.getInt("board_id")),
        SqlRows.text(rs, "name"),
        SqlRows.text(rs, "type"),
        options(SqlRows.text(rs, "options")));
  }

  private static List<CustomFieldOptions.Option> options(String json) {
    JsonNode root;
    try {
      root = JSON.readTree(json);
    } catch (JacksonException e) {
      return List.of();
    }
    List<CustomFieldOptions.Option> options = new ArrayList<>();
    if (!root.isArray() && !root.isObject()) {
      return options;
    }
    for (JsonNode option : root.values()) {
      @Nullable JsonNode id = option.isObject() ? option.get("id") : null;
      if (id == null || !id.isString()) {
        continue;
      }
      @Nullable JsonNode label = option.get("label");
      String text =
          label != null && (label.isString() || label.isNumber())
              ? label.asString()
              : id.asString();
      options.add(new CustomFieldOptions.Option(id.asString(), text, ""));
    }
    return options;
  }
}

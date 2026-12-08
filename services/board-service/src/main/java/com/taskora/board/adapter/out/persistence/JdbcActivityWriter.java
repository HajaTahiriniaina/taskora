package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.PhpJsonEncoder;
import com.taskora.board.domain.model.UserId;
import java.time.LocalDateTime;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Écriture de {@code taskora.activity} dans la transaction courante (B-ADR-14 point 6) : {@code
 * created_at} en heure murale de Paris ({@link LegacyClock}), {@code data} par {@link
 * PhpJsonEncoder} (jamais Jackson, R5 ; {@code []} sans donnée comme {@code json_encode([])}),
 * {@code external_actor} {@code NULL}.
 */
public class JdbcActivityWriter implements ActivityWriterPort {
  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcActivityWriter(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public void write(
      CardId card, @Nullable UserId actor, String type, Map<String, @Nullable Object> data) {
    write(card, actor, type, data, clock.nowWall());
  }

  @Override
  public void write(
      CardId card,
      @Nullable UserId actor,
      String type,
      Map<String, @Nullable Object> data,
      LocalDateTime at) {
    jdbc.sql(
            "INSERT INTO activity (type, data, created_at, card_id, actor_id, external_actor)"
                + " VALUES (?, ?, ?, ?, ?, NULL)")
        .param(type)
        .param(PhpJsonEncoder.encode(data))
        .param(at)
        .param(card.value())
        .param(actor == null ? null : actor.value())
        .update();
  }
}

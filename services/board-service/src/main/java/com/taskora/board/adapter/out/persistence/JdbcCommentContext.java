package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CommentContext;
import com.taskora.board.application.port.out.CommentContextPort;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentMentions;
import com.taskora.board.domain.model.UserId;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Contexte de la notification d'un commentaire en trois requêtes, quel que soit le tableau : carte
 * (titre, tableau, créateur) et nom de l'auteur, assignés (id croissant), membres du tableau (id
 * croissant).
 */
public class JdbcCommentContext implements CommentContextPort {
  private final JdbcClient jdbc;

  public JdbcCommentContext(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Ligne de la carte et nom de l'auteur. */
  private record CardRow(String title, int board, @Nullable Integer creator, String authorName) {}

  @Override
  public CommentContext load(CardId card, UserId author) {
    CardRow row =
        jdbc.sql(
                "SELECT c.title, c.board_id, c.created_by_id,"
                    + " (SELECT u.name FROM `user` u WHERE u.id = ?) AS author_name"
                    + " FROM card c WHERE c.id = ?")
            .param(author.value())
            .param(card.value())
            .query((rs, n) -> {
              int creator = rs.getInt("created_by_id");
              Integer creatorId = rs.wasNull() ? null : creator;
              String name = rs.getString("author_name");
              return new CardRow(
                  SqlRows.text(rs, "title"),
                  rs.getInt("board_id"),
                  creatorId,
                  name == null ? "" : name);
            })
            .optional()
            .orElseThrow(ResourceNotFoundException::new);
    List<UserId> assignees =
        jdbc.sql(
                "SELECT a.user_id FROM card_assignee a JOIN `user` u ON u.id = a.user_id"
                    + " WHERE a.card_id = ? ORDER BY a.user_id")
            .param(card.value())
            .query((rs, n) -> new UserId(rs.getInt("user_id")))
            .list();
    List<CommentMentions.Member> members =
        jdbc.sql(
                "SELECT u.id, u.name FROM board_member m JOIN `user` u ON u.id = m.user_id"
                    + " WHERE m.board_id = ? ORDER BY u.id")
            .param(row.board())
            .query((rs, n) ->
                new CommentMentions.Member(new UserId(rs.getInt("id")), SqlRows.text(rs, "name")))
            .list();
    Integer creator = row.creator();
    return new CommentContext(
        new BoardId(row.board()),
        row.title(),
        assignees,
        creator == null ? null : new UserId(creator),
        members,
        row.authorName());
  }
}

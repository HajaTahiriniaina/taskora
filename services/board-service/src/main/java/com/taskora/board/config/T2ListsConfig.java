package com.taskora.board.config;

import com.taskora.board.adapter.out.persistence.JdbcCardCommands;
import com.taskora.board.adapter.out.persistence.JdbcListCommands;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.CardCommandPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.ListCommandPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UserDirectoryPort;
import com.taskora.board.application.service.CardPlacementService;
import com.taskora.board.application.service.ListCommandService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage du lot A de la tranche T2 : listes, positions, numérotation, archives et corbeille.
 * Les transactions passent par {@code JdbcUnitOfWork} (reprise du cas d'utilisation entier sur
 * 1213, 1205 et 1020, métrique {@code board_tx_retry_exhausted_total}).
 */
@Configuration(proxyBeanMethods = false)
public class T2ListsConfig {

  @Bean
  public JdbcListCommands listCommands(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcListCommands(jdbc, clock);
  }

  @Bean
  public JdbcCardCommands cardCommands(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcCardCommands(jdbc, clock);
  }

  @Bean
  public ListCommandService listCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort childAccess,
      ListCommandPort lists,
      RequestBodyParser parser,
      Clock clock) {
    return new ListCommandService(unitOfWork, boardAccess, childAccess, lists, parser, clock);
  }

  @Bean
  public CardPlacementService cardPlacementService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      ListCommandPort lists,
      CardCommandPort cards,
      CardReadModelPort reads,
      ActivityWriterPort activity,
      OutboxPort outbox,
      UserDirectoryPort users,
      RequestBodyParser parser,
      Clock clock) {
    return new CardPlacementService(
        unitOfWork, access, lists, cards, reads, activity, outbox, users, parser, clock);
  }
}

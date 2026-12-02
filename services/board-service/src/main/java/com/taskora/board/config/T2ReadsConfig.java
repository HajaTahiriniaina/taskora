package com.taskora.board.config;

import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.read.JdbcArchiveTrashReadModel;
import com.taskora.board.adapter.out.persistence.read.JdbcCardSearch;
import com.taskora.board.application.port.out.ArchiveTrashReadPort;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.CardSearchPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.ArchiveTrashQueryService;
import com.taskora.board.application.service.CardListingService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Lectures de la tranche T2, lot C : pages de cartes filtrées, chargement groupé, archives et
 * corbeille d'un tableau. Ne modifie ni {@code T2CoreConfig} ni {@code UseCaseConfig}.
 */
@Configuration(proxyBeanMethods = false)
public class T2ReadsConfig {

  @Bean
  public JdbcCardSearch cardSearch(JdbcClient jdbc, Clock clock) {
    return new JdbcCardSearch(jdbc, clock);
  }

  @Bean
  public JdbcArchiveTrashReadModel archiveTrashReadModel(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcArchiveTrashReadModel(jdbc, clock);
  }

  @Bean
  public CardListingService cardListingService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort childAccess,
      CardSearchPort search,
      CardReadModelPort reads) {
    return new CardListingService(unitOfWork, boardAccess, childAccess, search, reads);
  }

  @Bean
  public ArchiveTrashQueryService archiveTrashQueryService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort access,
      ArchiveTrashReadPort archives,
      CardReadModelPort reads) {
    return new ArchiveTrashQueryService(unitOfWork, access, archives, reads);
  }
}

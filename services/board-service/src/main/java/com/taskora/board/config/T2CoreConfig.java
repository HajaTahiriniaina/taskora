package com.taskora.board.config;

import com.taskora.board.adapter.out.persistence.JdbcActivityWriter;
import com.taskora.board.adapter.out.persistence.JdbcChildAccessQuery;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.read.JdbcCardReadModel;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.CardQueryService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Socle partagé de la tranche T2 (lot 0) : accès aux ressources enfants, historique, modèle de
 * lecture des cartes et fiche d'une carte. Les lots A, B et C ont chacun leur classe de
 * configuration ({@code T2ListsConfig}, {@code T2CardsConfig}, {@code T2ReadsConfig}) et leurs
 * contrôleurs ; aucun ne modifie ce fichier ni {@code UseCaseConfig}, {@code AdapterInConfig},
 * {@code PersistenceConfig}.
 */
@Configuration(proxyBeanMethods = false)
public class T2CoreConfig {

  @Bean
  public JdbcChildAccessQuery childAccessQuery(JdbcClient jdbc) {
    return new JdbcChildAccessQuery(jdbc);
  }

  @Bean
  public JdbcActivityWriter activityWriter(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcActivityWriter(jdbc, clock);
  }

  @Bean
  public JdbcCardReadModel cardReadModel(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcCardReadModel(jdbc, clock);
  }

  @Bean
  public CardQueryService cardQueryService(
      UnitOfWorkPort unitOfWork, ChildAccessQueryPort access, CardReadModelPort reads) {
    return new CardQueryService(unitOfWork, access, reads);
  }
}

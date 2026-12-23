package com.taskora.board.config;

import com.taskora.board.adapter.out.html.OwaspRichTextSanitizer;
import com.taskora.board.adapter.out.persistence.JdbcCardEditor;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.read.JdbcActivityReader;
import com.taskora.board.adapter.out.symfony.SymfonyThumbnailClient;
import com.taskora.board.application.port.out.ActivityReaderPort;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.CardEditorPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.RichTextSanitizerPort;
import com.taskora.board.application.port.out.ThumbnailPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UserDirectoryPort;
import com.taskora.board.application.service.CardActivityService;
import com.taskora.board.application.service.ToggleAssigneeService;
import com.taskora.board.application.service.UpdateCardService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage du lot B de la tranche T2 : modification d'une carte, assignation, historique,
 * nettoyage HTML (politique {@code app.rich_text}) et miniature des couvertures. Complète {@code
 * T2CoreConfig} sans la modifier.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageEndpointProperties.class)
public class T2CardsConfig {

  @Bean
  public OwaspRichTextSanitizer richTextSanitizer() {
    return new OwaspRichTextSanitizer();
  }

  @Bean
  public JdbcCardEditor cardEditor(JdbcClient jdbc) {
    return new JdbcCardEditor(jdbc);
  }

  @Bean
  public JdbcActivityReader activityReader(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcActivityReader(jdbc, clock);
  }

  @Bean
  public SymfonyThumbnailClient thumbnailClient(
      BoardProperties properties,
      StorageEndpointProperties storage,
      NotificationEndpointProperties notification) {
    StorageEndpointProperties.Target target = storage.target(properties, notification);
    return new SymfonyThumbnailClient(target.url(), target.secret());
  }

  @Bean
  public UpdateCardService updateCardService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CardEditorPort cards,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UserDirectoryPort users,
      CardReadModelPort reads,
      RequestBodyParser parser,
      ThumbnailPort thumbnails,
      RichTextSanitizerPort sanitizer) {
    return new UpdateCardService(
        unitOfWork, access, cards, activities, outbox, users, reads, parser, thumbnails, sanitizer);
  }

  @Bean
  public ToggleAssigneeService toggleAssigneeService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CardEditorPort cards,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UserDirectoryPort users,
      CardReadModelPort reads,
      RequestBodyParser parser) {
    return new ToggleAssigneeService(
        unitOfWork, access, cards, activities, outbox, users, reads, parser);
  }

  @Bean
  public CardActivityService cardActivityService(
      UnitOfWorkPort unitOfWork, ChildAccessQueryPort access, ActivityReaderPort activities) {
    return new CardActivityService(unitOfWork, access, activities);
  }
}

package com.taskora.board.config;

import com.taskora.board.adapter.out.html.JsoupCommentHtml;
import com.taskora.board.adapter.out.persistence.JdbcAttachmentKeys;
import com.taskora.board.adapter.out.persistence.JdbcCommentCommands;
import com.taskora.board.adapter.out.persistence.JdbcCommentContext;
import com.taskora.board.adapter.out.persistence.JdbcCommentFileKeys;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.symfony.SymfonyStorageInspectionClient;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.AttachmentKeysPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.CommentContextPort;
import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.RichTextSanitizerPort;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.AddCommentService;
import com.taskora.board.application.service.DeleteCommentService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage de la tranche T4 (B-ADR-16) : commentaires, mentions et fichiers postés dans un
 * commentaire. Complète les configurations T2 et T3 sans les modifier.
 */
@Configuration(proxyBeanMethods = false)
public class T4Config {

  @Bean
  public JdbcCommentCommands commentCommands(JdbcClient jdbc, LegacyClock clock) {
    return new JdbcCommentCommands(jdbc, clock);
  }

  @Bean
  public JdbcAttachmentKeys attachmentKeys(JdbcClient jdbc) {
    return new JdbcAttachmentKeys(jdbc);
  }

  @Bean
  public JdbcCommentContext commentContext(JdbcClient jdbc) {
    return new JdbcCommentContext(jdbc);
  }

  @Bean
  public JdbcCommentFileKeys commentFileKeys(JdbcClient jdbc) {
    return new JdbcCommentFileKeys(jdbc);
  }

  @Bean
  public JsoupCommentHtml commentHtml() {
    return new JsoupCommentHtml();
  }

  @Bean
  public SymfonyStorageInspectionClient storageInspectionClient(
      BoardProperties properties,
      StorageEndpointProperties storage,
      NotificationEndpointProperties notification) {
    StorageEndpointProperties.Target target = storage.target(properties, notification);
    return new SymfonyStorageInspectionClient(target.url(), target.secret());
  }

  @Bean
  public AddCommentService addCommentService(
      ChildAccessQueryPort access,
      RequestBodyParser parser,
      RichTextSanitizerPort sanitizer,
      CommentHtmlPort html,
      AttachmentKeysPort keys,
      StorageInspectionPort storage,
      CommentContextPort context,
      CommentCommandPort comments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      LegacyClock wallClock,
      Clock clock) {
    return new AddCommentService(
        access,
        parser,
        sanitizer,
        html,
        keys,
        storage,
        context,
        comments,
        activities,
        outbox,
        unitOfWork,
        wallClock,
        clock);
  }

  @Bean
  public DeleteCommentService deleteCommentService(
      ChildAccessQueryPort access,
      CommentCommandPort comments,
      CommentFileKeysPort files,
      CommentHtmlPort html,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    return new DeleteCommentService(access, comments, files, html, outbox, unitOfWork, clock);
  }
}

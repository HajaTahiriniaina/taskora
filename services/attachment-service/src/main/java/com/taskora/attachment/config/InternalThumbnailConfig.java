package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.InternalThumbnailController;
import com.taskora.attachment.adapter.out.persistence.JdbcThumbnailCandidateQuery;
import com.taskora.attachment.adapter.out.persistence.JdbcThumbnailKeyWrite;
import com.taskora.attachment.application.port.in.EnsureThumbnailUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort;
import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.service.EnsureThumbnailService;
import com.taskora.attachment.application.service.FileIngestion;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage de la miniature à la demande (T4, A-ATT-26). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class InternalThumbnailConfig {
  /** Miniatures à la demande simultanées (DV-29). */
  private static final int CONCURRENCY = 2;

  /** Sous les 4 s d'attente de board (DV-29). */
  private static final Duration SLOT_WAIT = Duration.ofSeconds(3);

  @Bean
  ThumbnailCandidateQueryPort thumbnailCandidateQuery(JdbcClient jdbc) {
    return new JdbcThumbnailCandidateQuery(jdbc);
  }

  @Bean
  ThumbnailKeyWritePort thumbnailKeyWrite(JdbcClient jdbc) {
    return new JdbcThumbnailKeyWrite(jdbc);
  }

  @Bean
  EnsureThumbnailUseCase ensureThumbnail(
      ThumbnailCandidateQueryPort candidates,
      ThumbnailKeyWritePort thumbKeys,
      ObjectStoragePort storage,
      FileIngestion ingestion,
      UnitOfWorkPort unitOfWork) {
    return new EnsureThumbnailService(
        candidates, thumbKeys, storage, ingestion, unitOfWork, CONCURRENCY, SLOT_WAIT);
  }

  @Bean
  InternalThumbnailController internalThumbnailController(EnsureThumbnailUseCase useCase) {
    return new InternalThumbnailController(useCase);
  }
}

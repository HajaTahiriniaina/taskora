package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.InternalErrorAdvice;
import com.taskora.attachment.adapter.in.web.InternalStorageController;
import com.taskora.attachment.adapter.out.persistence.JdbcStorageReleaseReceipt;
import com.taskora.attachment.application.port.in.InspectStorageUseCase;
import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageReleaseReceiptPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.service.InspectStorageService;
import com.taskora.attachment.application.service.ReleaseStorageKeysService;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage de l'inspection et de la libération (T4, A-ATT-26). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class InternalStorageConfig {
  /** Sous les 3 s d'attente de board (DV-31). */
  private static final Duration INSPECT_DEADLINE = Duration.ofMillis(2500);

  @Bean
  StorageReleaseReceiptPort storageReleaseReceipt(JdbcClient jdbc) {
    return new JdbcStorageReleaseReceipt(jdbc, Clock.systemUTC());
  }

  @Bean
  InspectStorageUseCase inspectStorage(ObjectStoragePort storage) {
    return new InspectStorageService(storage, Clock.systemUTC(), INSPECT_DEADLINE);
  }

  @Bean
  ReleaseStorageKeysUseCase releaseStorageKeys(
      StorageReleaseReceiptPort receipts, ObjectStoragePort storage, UnitOfWorkPort unitOfWork) {
    return new ReleaseStorageKeysService(receipts, storage, unitOfWork);
  }

  @Bean
  InternalStorageController internalStorageController(
      InspectStorageUseCase inspect, ReleaseStorageKeysUseCase release) {
    return new InternalStorageController(inspect, release);
  }

  @Bean
  InternalErrorAdvice internalErrorAdvice() {
    return new InternalErrorAdvice();
  }
}

package com.taskora.imports.config;

import com.taskora.imports.adapter.out.internal.HttpAttachmentImportClient;
import com.taskora.imports.adapter.out.internal.HttpBoardAbandonClient;
import com.taskora.imports.adapter.out.internal.HttpBoardImportClient;
import com.taskora.imports.adapter.out.persistence.JdbcBoardAccess;
import com.taskora.imports.adapter.out.persistence.JdbcFileClaim;
import com.taskora.imports.adapter.out.persistence.JdbcTrelloImportFile;
import com.taskora.imports.adapter.out.persistence.JdbcUnitOfWork;
import com.taskora.imports.adapter.out.persistence.JdbcUserDirectory;
import com.taskora.imports.adapter.out.storage.LocalTemporaryFiles;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.application.port.out.MonotonicClockPort;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.application.port.out.TrelloImportFilePort;
import com.taskora.imports.application.port.out.UnitOfWorkPort;
import com.taskora.imports.application.port.out.UserDirectoryPort;
import com.taskora.imports.application.service.AbandonFilesService;
import com.taskora.imports.application.service.AbandonLimits;
import com.taskora.imports.application.service.CheckTrelloCredentialsService;
import com.taskora.imports.application.service.ImportTrelloService;
import com.taskora.imports.application.service.TransferFilesService;
import com.taskora.imports.application.service.TransferLimits;
import com.taskora.imports.application.service.TrelloFilesService;
import com.taskora.imports.application.tx.FileOutcomeTransactions;
import com.taskora.imports.domain.trello.TrelloExportParser;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Assemblage des cas d'utilisation. */
@Configuration(proxyBeanMethods = false)
public class UseCaseConfig {

  @Bean
  UserDirectoryPort userDirectory(JdbcClient jdbc) {
    return new JdbcUserDirectory(jdbc);
  }

  @Bean
  BoardImportPort boardImport(ImportProperties properties) {
    return new HttpBoardImportClient(properties.boardInternalUrl(), properties.secretToBoard());
  }

  @Bean
  ImportTrelloService importTrello(
      ImportProperties properties,
      KnownUsersPort knownUsers,
      BoardImportPort board,
      LegacyClockPort clock) {
    TrelloExportParser parser = new TrelloExportParser(properties.legacyZone());
    return new ImportTrelloService(parser, knownUsers, board, clock);
  }

  @Bean
  CheckTrelloCredentialsService checkTrelloCredentials(TrelloClientPort client) {
    return new CheckTrelloCredentialsService(client);
  }

  @Bean
  MonotonicClockPort monotonicClock() {
    return System::nanoTime;
  }

  @Bean
  TransferLimits transferLimits() {
    return TransferLimits.defaults();
  }

  @Bean
  TrelloFilesService trelloFiles(JdbcClient jdbc, TrelloImportFilePort files) {
    return new TrelloFilesService(new JdbcBoardAccess(jdbc), files);
  }

  @Bean
  TrelloImportFilePort trelloImportFiles(JdbcOperations jdbc) {
    return new JdbcTrelloImportFile(jdbc);
  }

  @Bean
  TransferFilesService transferFiles(
      ImportProperties properties,
      JdbcOperations jdbc,
      PlatformTransactionManager transactionManager,
      TrelloImportFilePort files,
      TrelloClientPort trello,
      MonotonicClockPort clock,
      TransferLimits limits) {
    FileClaimPort claims = new JdbcFileClaim(jdbc);
    UnitOfWorkPort unitOfWork = new JdbcUnitOfWork(new TransactionTemplate(transactionManager));
    return new TransferFilesService(
        files,
        claims,
        new FileOutcomeTransactions(unitOfWork, claims, files),
        trello,
        new HttpAttachmentImportClient(
            properties.attachmentInternalUrl(), properties.secretToAttachment()),
        new LocalTemporaryFiles(),
        clock,
        limits);
  }

  @Bean
  AbandonLimits abandonLimits() {
    return AbandonLimits.defaults();
  }

  @Bean
  AbandonFilesService abandonFiles(
      ImportProperties properties,
      JdbcOperations jdbc,
      PlatformTransactionManager transactionManager,
      TrelloImportFilePort files,
      MonotonicClockPort clock,
      AbandonLimits limits) {
    FileClaimPort claims = new JdbcFileClaim(jdbc);
    UnitOfWorkPort unitOfWork = new JdbcUnitOfWork(new TransactionTemplate(transactionManager));
    return new AbandonFilesService(
        claims,
        new FileOutcomeTransactions(unitOfWork, claims, files),
        new HttpBoardAbandonClient(properties.boardInternalUrl(), properties.secretToBoard()),
        clock,
        limits);
  }
}

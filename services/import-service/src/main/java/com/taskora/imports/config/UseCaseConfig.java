package com.taskora.imports.config;

import com.taskora.imports.adapter.out.internal.HttpBoardImportClient;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.application.service.CheckTrelloCredentialsService;
import com.taskora.imports.application.service.ImportTrelloService;
import com.taskora.imports.domain.trello.TrelloExportParser;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Assemblage des cas d'utilisation. */
@Configuration(proxyBeanMethods = false)
public class UseCaseConfig {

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
}

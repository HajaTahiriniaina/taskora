package com.taskora.board.config;

import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.BoardCopyReadPort;
import com.taskora.board.application.port.out.BoardReadModelPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.service.BoardCopyLimits;
import com.taskora.board.application.service.BoardCopyService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Copie d'un tableau pour l'application mobile (B-ADR-19). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BoardCopyProperties.class)
public class BoardCopyConfig {

  @Bean
  public BoardCopyService boardCopyService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort access,
      BoardReadModelPort boards,
      BoardCopyReadPort cards,
      BoardCopyProperties limits) {
    return new BoardCopyService(
        unitOfWork,
        access,
        boards,
        cards,
        new BoardCopyLimits(
            limits.places(), limits.waiting(), limits.maxWait(), limits.maxSize().toBytes()));
  }
}

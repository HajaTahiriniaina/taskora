package com.taskora.board.config;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Secret d'import-service ({@code board.import.secret} ← {@code INTERNAL_SECRET_IMPORT_TO_BOARD}),
 * facultatif (I-ADR-10 point 1) : une erreur de configuration de l'import ferme l'endpoint sans
 * arrêter le service qui sert les tableaux.
 *
 * @param secret secret accepté sur {@code /internal/imports/**} ; jamais dans {@link #toString()}
 */
@ConfigurationProperties("board.import")
public record ImportEndpointProperties(@Nullable String secret) {

  private static final String VARIABLE = "INTERNAL_SECRET_IMPORT_TO_BOARD";
  private static final int MIN_SECRET_LENGTH = 32;
  private static final Logger LOG = LoggerFactory.getLogger(ImportEndpointProperties.class);

  /** Secret utilisable, ou vide (endpoint fermé) ; la cause est journalisée sans valeur. */
  String accepted(BoardProperties board, NotificationEndpointProperties notification) {
    String value = secret == null ? "" : secret;
    if (value.isEmpty()) {
      LOG.info("{} absent : import Trello fermé (401).", VARIABLE);
      return "";
    }
    if (value.length() < MIN_SECRET_LENGTH
        || value.equals(board.internal().identityToBoardSecret())
        || value.equals(board.internal().boardToSymfonySecret())
        || value.equals(notification.secret())) {
      LOG.error(
          "{} refusé (moins de {} caractères ou égal à un autre secret) : import Trello fermé"
              + " (401).",
          VARIABLE,
          MIN_SECRET_LENGTH);
      return "";
    }
    return value;
  }

  @Override
  public String toString() {
    return "ImportEndpointProperties[secret masqué]";
  }
}

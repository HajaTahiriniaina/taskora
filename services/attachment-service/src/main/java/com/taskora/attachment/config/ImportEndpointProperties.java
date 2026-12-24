package com.taskora.attachment.config;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Secret d'import-service ({@code INTERNAL_SECRET_IMPORT_TO_ATTACHMENT}), facultatif (I-ADR-15
 * point 1) : une erreur de configuration de l'import ferme l'endpoint sans arrêter le service.
 *
 * @param secret secret accepté sur {@code /internal/imports/**}, vide pour tout refuser ; jamais
 *     dans {@link #toString()}
 */
record ImportEndpointProperties(String secret) {
  private static final String VARIABLE = "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT";
  private static final int MIN_SECRET_LENGTH = 32;
  private static final Logger LOG = LoggerFactory.getLogger(ImportEndpointProperties.class);

  /** Secret utilisable, ou vide ; la cause est journalisée sans valeur. */
  static ImportEndpointProperties of(@Nullable String value, String boardSecret) {
    if (value == null || value.isEmpty()) {
      LOG.info("{} absent : import Trello fermé (401).", VARIABLE);
      return new ImportEndpointProperties("");
    }
    if (value.length() < MIN_SECRET_LENGTH || value.equals(boardSecret)) {
      LOG.error(
          "{} refusé (moins de {} caractères ou égal à un autre secret) : import Trello fermé"
              + " (401).",
          VARIABLE,
          MIN_SECRET_LENGTH);
      return new ImportEndpointProperties("");
    }
    return new ImportEndpointProperties(value);
  }

  @Override
  public String toString() {
    return "ImportEndpointProperties[secret masqué]";
  }
}

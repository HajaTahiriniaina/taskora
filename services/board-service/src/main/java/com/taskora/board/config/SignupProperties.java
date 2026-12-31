package com.taskora.board.config;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lien d'inscription (SC-PROD-106), facultatif : {@code board.signup.secret} ← {@code
 * SIGNUP_INVITE_SECRET}, {@code board.signup.inviters} ← {@code TASKORA_INVITERS}. Une erreur de
 * configuration supprime les liens sans arrêter le service.
 *
 * @param secret clé de signature ; jamais dans {@link #toString()}
 * @param inviters adresses séparées par des virgules ; jamais dans {@link #toString()}
 */
@ConfigurationProperties("board.signup")
public record SignupProperties(@Nullable String secret, @Nullable String inviters) {

  private static final String VARIABLE = "SIGNUP_INVITE_SECRET";
  private static final int MIN_SECRET_LENGTH = 32;
  private static final Logger LOG = LoggerFactory.getLogger(SignupProperties.class);

  /** Secret utilisable, ou vide (aucun lien) ; la cause est journalisée sans valeur. */
  String accepted(
      BoardProperties board,
      NotificationEndpointProperties notification,
      StorageEndpointProperties storage,
      ImportEndpointProperties importEndpoint) {
    String value = secret == null ? "" : secret;
    if (value.isBlank()) {
      LOG.info("{} absent : aucun lien d'inscription.", VARIABLE);
      return "";
    }
    if (value.length() < MIN_SECRET_LENGTH
        || value.equals(board.internal().identityToBoardSecret())
        || value.equals(notification.secret())
        || value.equals(storage.secret())
        || value.equals(importEndpoint.secret())) {
      LOG.error(
          "{} refusé (moins de {} caractères ou égal à un autre secret) : aucun lien"
              + " d'inscription.",
          VARIABLE,
          MIN_SECRET_LENGTH);
      return "";
    }
    return value;
  }

  @Override
  public String toString() {
    return "SignupProperties[valeurs masquées]";
  }
}

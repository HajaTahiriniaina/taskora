package com.taskora.imports.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Valide l'environnement avant toute connexion (I-ADR-6, SC-IMPORT-034). */
public final class ConfigurationGuard {
  /** Secrets d'autres services et identifiants Trello : leur présence est un refus. */
  private static final List<String> FORBIDDEN =
      List.of(
          "INTERNAL_API_SECRET",
          "INTERNAL_SECRET_BOARD_TO_SYMFONY",
          "INTERNAL_SECRET_IDENTITY_TO_BOARD",
          "INTERNAL_SECRET_BOARD_TO_ATTACHMENT",
          "INTERNAL_SECRET_BOARD_TO_NOTIFICATION",
          "JWT_PASSPHRASE",
          "JWT_SECRET_KEY",
          "AWS_SECRET_ACCESS_KEY",
          "VAPID_PRIVATE_KEY",
          "TRELLO_KEY",
          "TRELLO_TOKEN");

  private static final int MIN_SECRET_LENGTH = 32;
  private static final String INTERNAL_URL = "http://web:8088";

  private ConfigurationGuard() {}

  /**
   * Lit et valide les variables.
   *
   * @param env lecture d'une variable d'environnement (nul si absente)
   * @return configuration
   * @throws ConfigurationException refus, message sans valeur
   */
  public static ImportProperties validate(Function<String, @Nullable String> env) {
    for (String name : FORBIDDEN) {
      if (!raw(env, name).isEmpty()) {
        throw new ConfigurationException(name + " ne doit pas être fourni à import-service.");
      }
    }
    String dbPassword = raw(env, "IMPORT_DB_PASSWORD");
    if (dbPassword.isEmpty()) {
      throw new ConfigurationException("IMPORT_DB_PASSWORD est obligatoire.");
    }
    String toBoard = secret(env, "INTERNAL_SECRET_IMPORT_TO_BOARD", List.of(dbPassword));
    String toAttachment =
        secret(env, "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT", List.of(dbPassword, toBoard));
    return new ImportProperties(
        orDefault(env, "IMPORT_DB_URL", "jdbc:mariadb://database:3306/taskora"),
        orDefault(env, "IMPORT_DB_USER", "import"),
        dbPassword,
        toBoard,
        toAttachment,
        internalUrl(env, "BOARD_INTERNAL_URL"),
        internalUrl(env, "ATTACHMENT_INTERNAL_URL"),
        zone(orDefault(env, "LEGACY_ZONE", "Europe/Paris")),
        Path.of(orDefault(env, "JWT_PUBLIC_KEY_PATH", "/run/taskora/jwt/public.pem")),
        "on".equals(raw(env, "IMPORT_ROUTING_MARKER")));
  }

  private static String secret(
      Function<String, @Nullable String> env, String name, List<String> taken) {
    String value = raw(env, name);
    if (value.length() < MIN_SECRET_LENGTH || taken.contains(value)) {
      throw new ConfigurationException(name + " est vide, trop court ou réutilisé.");
    }
    return value;
  }

  private static String internalUrl(Function<String, @Nullable String> env, String name) {
    String value = orDefault(env, name, INTERNAL_URL);
    try {
      URI uri = new URI(value);
      boolean http = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
      if (http
          && uri.getHost() != null
          && uri.getRawUserInfo() == null
          && uri.getRawQuery() == null
          && uri.getRawFragment() == null) {
        return value;
      }
    } catch (URISyntaxException e) {
      // Même refus qu'une URL incomplète : la valeur n'apparaît jamais.
    }
    throw new ConfigurationException(name + " est invalide.");
  }

  private static ZoneId zone(String value) {
    try {
      return ZoneId.of(value);
    } catch (DateTimeException e) {
      throw new ConfigurationException("LEGACY_ZONE doit être un fuseau horaire valide.");
    }
  }

  private static String raw(Function<String, @Nullable String> env, String name) {
    String value = env.apply(name);
    return value == null ? "" : value;
  }

  private static String orDefault(
      Function<String, @Nullable String> env, String name, String fallback) {
    String value = raw(env, name);
    return value.isEmpty() ? fallback : value;
  }
}

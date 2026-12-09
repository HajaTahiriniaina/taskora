package com.taskora.attachment.config;

import com.taskora.attachment.domain.model.PhpString;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Validation de la configuration <b>avant</b> toute connexion (A-ATT-7). Les variables sont lues
 * par leur <b>nom</b> (celui du tableau d'A-ATT-7 : {@code STORAGE_DRIVER}, {@code AWS_S3_BUCKET}…)
 * dans l'{@code Environment} de Spring : variables d'environnement, propriétés système ou
 * propriétés de test portant ces mêmes noms.
 */
public final class ConfigurationGuard {
  /** Secrets d'autres services (U12) : leur présence est un refus. */
  static final List<String> FORBIDDEN =
      List.of(
          "INTERNAL_API_SECRET",
          "INTERNAL_SECRET_BOARD_TO_SYMFONY",
          "INTERNAL_SECRET_IDENTITY_TO_BOARD",
          "JWT_PASSPHRASE",
          "JWT_SECRET_KEY");

  static final int MIN_INTERNAL_SECRET_LENGTH = 32;

  /** Un téléversement : fichier reçu et copie de travail de 105 Mio chacun. */
  static final long BYTES_PER_UPLOAD = 2L * 105 * 1024 * 1024;

  private ConfigurationGuard() {}

  /**
   * Valide la configuration.
   *
   * @param variables valeur d'une variable par son nom, ou nul si absente
   * @param tmpUsableBytes espace libre de {@code java.io.tmpdir}
   * @return configuration validée
   * @throws ConfigurationException refus, message exact d'A-ATT-7, sans valeur
   */
  public static AttachmentProperties validate(
      Function<String, @Nullable String> variables, long tmpUsableBytes) {
    for (String name : FORBIDDEN) {
      if (!raw(variables, name).isEmpty()) {
        throw new ConfigurationException(name + " ne doit pas être fourni à attachment-service.");
      }
    }

    String dbPassword = raw(variables, "ATTACHMENT_DB_PASSWORD");
    if (dbPassword.isEmpty()) {
      throw new ConfigurationException("ATTACHMENT_DB_PASSWORD est obligatoire.");
    }

    String awsSecret = raw(variables, "AWS_SECRET_ACCESS_KEY");
    String internalSecret = raw(variables, "INTERNAL_SECRET_BOARD_TO_ATTACHMENT");
    if (internalSecret.length() < MIN_INTERNAL_SECRET_LENGTH
        || internalSecret.equals(dbPassword)
        || internalSecret.equals(awsSecret)) {
      throw new ConfigurationException(
          "INTERNAL_SECRET_BOARD_TO_ATTACHMENT est vide, trop court ou réutilisé.");
    }

    AttachmentProperties.StorageDriver driver =
        "s3".equals(PhpString.trim(raw(variables, "STORAGE_DRIVER")).toLowerCase(Locale.ROOT))
            ? AttachmentProperties.StorageDriver.S3
            : AttachmentProperties.StorageDriver.LOCAL;
    String bucket = raw(variables, "AWS_S3_BUCKET");
    String region = raw(variables, "AWS_S3_REGION");
    if (driver == AttachmentProperties.StorageDriver.S3 && (bucket.isEmpty() || region.isEmpty())) {
      throw new ConfigurationException(
          "STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION.");
    }

    URI endpoint =
        absoluteUrl(
            raw(variables, "AWS_S3_ENDPOINT"), "AWS_S3_ENDPOINT doit être une URL absolue.");
    URI publicUrl =
        absoluteUrl(
            raw(variables, "AWS_S3_PUBLIC_URL"), "AWS_S3_PUBLIC_URL doit être une URL absolue.");
    String trimmedPrefix = PhpString.trim(raw(variables, "AWS_S3_PREFIX"), "/");
    String prefix = trimmedPrefix.isEmpty() ? "" : trimmedPrefix + "/";

    int concurrency = concurrency(raw(variables, "ATTACHMENT_UPLOAD_CONCURRENCY"));
    if (tmpUsableBytes < concurrency * BYTES_PER_UPLOAD) {
      throw new ConfigurationException("Espace temporaire insuffisant pour les téléversements.");
    }

    String gotenberg = orDefault(variables, "GOTENBERG_URL", "http://converter:3000");
    URI gotenbergUrl = absoluteUrl(gotenberg, "GOTENBERG_URL doit être une URL absolue.");
    if (gotenbergUrl == null) {
      throw new ConfigurationException("GOTENBERG_URL doit être une URL absolue.");
    }

    return new AttachmentProperties(
        orDefault(variables, "ATTACHMENT_DB_URL", "jdbc:mariadb://database:3306/taskora"),
        orDefault(variables, "ATTACHMENT_DB_USER", "attachment"),
        dbPassword,
        zone(orDefault(variables, "LEGACY_ZONE", "Europe/Paris")),
        driver,
        emptyToNull(bucket),
        emptyToNull(region),
        emptyToNull(raw(variables, "AWS_ACCESS_KEY_ID")),
        emptyToNull(awsSecret),
        endpoint,
        prefix,
        publicUrl,
        Path.of(orDefault(variables, "ATTACHMENT_LOCAL_DIR", "/srv/uploads")),
        gotenbergUrl,
        internalSecret,
        Path.of(orDefault(variables, "JWT_PUBLIC_KEY_PATH", "/run/taskora/jwt/public.pem")),
        "on".equals(raw(variables, "ATTACHMENT_ROUTING_MARKER")),
        concurrency);
  }

  private static String raw(Function<String, @Nullable String> variables, String name) {
    String value = variables.apply(name);
    return value == null ? "" : value;
  }

  private static String orDefault(
      Function<String, @Nullable String> variables, String name, String fallback) {
    String value = raw(variables, name);
    return value.isEmpty() ? fallback : value;
  }

  private static @Nullable String emptyToNull(String value) {
    return value.isEmpty() ? null : value;
  }

  /** Vide : aucune URL ; sinon URL absolue {@code http(s)} avec hôte. */
  private static @Nullable URI absoluteUrl(String value, String message) {
    if (value.isEmpty()) {
      return null;
    }
    URI uri;
    try {
      uri = new URI(value);
    } catch (URISyntaxException e) {
      throw new ConfigurationException(message);
    }
    String scheme = uri.getScheme();
    String host = uri.getHost();
    if (scheme == null
        || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
        || host == null
        || host.isEmpty()) {
      throw new ConfigurationException(message);
    }
    return uri;
  }

  /** Défaut 4 ; valeur non entière ou inférieure à 1 : refus (par défaut, à confirmer). */
  private static int concurrency(String value) {
    if (value.isEmpty()) {
      return 4;
    }
    try {
      int n = Integer.parseInt(value.trim());
      if (n >= 1) {
        return n;
      }
    } catch (NumberFormatException e) {
      // refus ci-dessous
    }
    throw new ConfigurationException("ATTACHMENT_UPLOAD_CONCURRENCY doit être un entier positif.");
  }

  /** Fuseau de l'historique ; inconnu : refus (par défaut, à confirmer). */
  private static ZoneId zone(String value) {
    try {
      return ZoneId.of(value);
    } catch (DateTimeException e) {
      throw new ConfigurationException("LEGACY_ZONE doit être un fuseau horaire valide.");
    }
  }
}

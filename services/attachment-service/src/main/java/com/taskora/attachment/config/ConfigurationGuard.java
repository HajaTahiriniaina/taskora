package com.taskora.attachment.config;

import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Validation de la configuration <b>avant</b> toute connexion (A-ATT-7). Les variables sont lues
 * par leur <b>nom</b> (celui du tableau d'A-ATT-7 : {@code STORAGE_DRIVER}, {@code AWS_S3_BUCKET}…)
 * dans l'{@code Environment} de Spring : variables d'environnement, propriétés système ou
 * propriétés de test portant ces mêmes noms.
 */
public final class ConfigurationGuard {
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}

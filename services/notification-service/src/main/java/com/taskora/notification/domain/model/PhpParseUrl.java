package com.taskora.notification.domain.model;

import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Port de {@code parse_url} de PHP 8.4 (N-ADR-5 point 1 a). */
public final class PhpParseUrl {

  private PhpParseUrl() {}

  /**
   * Composants rendus par {@code parse_url} ; nul : composant absent.
   *
   * @param scheme schéma
   * @param user utilisateur
   * @param pass mot de passe
   * @param host hôte
   * @param port port
   * @param path chemin
   * @param query requête
   * @param fragment fragment
   */
  public record Parts(
      @Nullable String scheme,
      @Nullable String user,
      @Nullable String pass,
      @Nullable String host,
      @Nullable Integer port,
      @Nullable String path,
      @Nullable String query,
      @Nullable String fragment) {}

  /**
   * Analyse une URL.
   *
   * @param url URL
   * @return composants, ou vide quand PHP rend {@code false}
   */
  public static Optional<Parts> parse(String url) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

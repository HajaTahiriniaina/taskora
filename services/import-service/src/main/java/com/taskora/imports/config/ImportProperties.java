package com.taskora.imports.config;

import java.nio.file.Path;
import java.time.ZoneId;

/**
 * Configuration validée (I-ADR-6) ; {@code toString()} sans aucune valeur.
 *
 * @param dbUrl URL JDBC
 * @param dbUser compte
 * @param dbPassword mot de passe
 * @param secretToBoard secret import → board
 * @param secretToAttachment secret import → attachment
 * @param boardInternalUrl URL interne de board-service
 * @param attachmentInternalUrl URL interne d'attachment-service
 * @param legacyZone fuseau historique
 * @param jwtPublicKeyPath clé publique JWT
 * @param routingMarker marqueur de routage actif
 */
public record ImportProperties(
    String dbUrl,
    String dbUser,
    String dbPassword,
    String secretToBoard,
    String secretToAttachment,
    String boardInternalUrl,
    String attachmentInternalUrl,
    ZoneId legacyZone,
    Path jwtPublicKeyPath,
    boolean routingMarker) {

  @Override
  public String toString() {
    return "ImportProperties[masquées]";
  }
}

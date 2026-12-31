package com.taskora.identity.support;

import java.util.ArrayList;
import java.util.List;

/**
 * Arguments de ligne de commande d'une application lancée pour de vrai contre la MariaDB de test
 * (démarrage, commandes serveur) : prioritaires sur l'environnement du poste.
 */
public final class AppArgs {
  public static final String CLAIM_SECRET = ApiTestBase.INTERNAL_SECRET;

  private AppArgs() {}

  /** Tout ce qu'il faut pour démarrer, hors variables d'inscription. */
  public static List<String> base() {
    TestKeys keys = TestKeys.shared();
    return new ArrayList<>(
        List.of(
            "--spring.datasource.url=" + MariaDbContainerSupport.jdbcUrl("identity"),
            "--spring.datasource.username=" + MariaDbContainerSupport.IDENTITY_USER,
            "--spring.datasource.password=" + MariaDbContainerSupport.IDENTITY_PASSWORD,
            "--identity.legacy.schema=taskora",
            "--identity.legacy.zone=Europe/Paris",
            "--identity.jwt.private-key-path=" + keys.privatePem(),
            "--identity.jwt.public-key-path=" + keys.publicPem(),
            "--JWT_PASSPHRASE=" + keys.passphrase(),
            "--identity.jwt.ttl=604800",
            "--identity.password.bcrypt-cost=4",
            "--INVITATION_CLAIM_URL=http://127.0.0.1:9",
            "--INVITATION_CLAIM_SECRET=" + CLAIM_SECRET));
  }
}

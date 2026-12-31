package com.taskora.identity.config;

import com.taskora.identity.domain.model.RegistrationMode;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationUnit;

/**
 * Propriétés identity.* (A13) : toutes alimentées par des variables d'environnement.
 *
 * <p>La liaison échoue au démarrage si INVITATION_CLAIM_URL ou INVITATION_CLAIM_SECRET est absent
 * ou blanc (A18, SC-IDENT-036).
 */
@ConfigurationProperties("identity")
public record IdentityProperties(
    Jwt jwt,
    Legacy legacy,
    Password password,
    Outbox outbox,
    Invitations invitations,
    Registration registration,
    @Nullable String publicUrl) {

  static final String REUSED_SIGNUP_SECRET =
      "SIGNUP_INVITE_SECRET doit être différent de INVITATION_CLAIM_SECRET et de JWT_PASSPHRASE.";

  /**
   * Valide les propriétés liées.
   *
   * @throws IllegalStateException si la section identity.invitations est absente (donc sans URL),
   *     ou si SIGNUP_INVITE_SECRET reprend un autre secret du service
   */
  public IdentityProperties {
    if (invitations == null) {
      throw new IllegalStateException(Invitations.INVALID_CLAIM_URL);
    }
    if (registration == null) {
      registration = new Registration(null, null);
    }
    String signupSecret = registration.effectiveSecret();
    if (!signupSecret.isEmpty()
        && (signupSecret.equals(invitations.claimSecret())
            || (jwt != null && signupSecret.equals(jwt.passphrase())))) {
      throw new IllegalStateException(REUSED_SIGNUP_SECRET);
    }
  }

  /**
   * Paire de clés Lexik (volume jwt_keys en lecture seule) et durée de vie des jetons.
   *
   * <p>La passphrase reste une {@code String} liée par Spring (m8, accepté) : le {@code char[]} qui
   * en est tiré pour BouncyCastle est effacé après le chargement de la clé ; elle n'apparaît jamais
   * dans {@link #toString()}.
   */
  public record Jwt(
      String privateKeyPath,
      String publicKeyPath,
      String passphrase,
      @DurationUnit(ChronoUnit.SECONDS) Duration ttl) {
    @Override
    public String toString() {
      return "Jwt[privateKeyPath=" + privateKeyPath + ", publicKeyPath=" + publicKeyPath + "]";
    }
  }

  /** Schéma historique (taskora) et fuseau de created_at (Europe/Paris, comme PHP). */
  public record Legacy(String schema, String zone) {}

  /**
   * Consommation des invitations par board-service (U12) : URL et secret obligatoires, sans repli,
   * utilisés ensemble et lus au moment de l'envoi.
   *
   * @param claimUrl URL de base ({@code INVITATION_CLAIM_URL})
   * @param claimSecret secret envoyé ({@code INVITATION_CLAIM_SECRET}), jamais dans {@link
   *     #toString()}
   */
  public record Invitations(String claimUrl, String claimSecret) {

    static final String MISSING_CLAIM_SECRET =
        "INVITATION_CLAIM_SECRET doit être défini et non vide.";
    static final String INVALID_CLAIM_URL =
        "INVITATION_CLAIM_URL doit être une URL http(s) absolue.";

    /**
     * Valide l'URL et le secret de consommation.
     *
     * @throws IllegalStateException si l'URL n'est pas une URL http(s) absolue avec hôte, ou si le
     *     secret est absent ou blanc (refus de démarrer ; message sans aucune valeur)
     */
    public Invitations {
      if (!isAbsoluteHttpUrl(claimUrl)) {
        throw new IllegalStateException(INVALID_CLAIM_URL);
      }
      if (claimSecret == null || claimSecret.isBlank()) {
        throw new IllegalStateException(MISSING_CLAIM_SECRET);
      }
    }

    private static boolean isAbsoluteHttpUrl(@Nullable String url) {
      if (url == null || url.isBlank()) {
        return false;
      }
      URI uri;
      try {
        uri = new URI(url);
      } catch (URISyntaxException e) {
        return false;
      }
      String scheme = uri.getScheme();
      String host = uri.getHost();
      return uri.isAbsolute()
          && scheme != null
          && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
          && host != null
          && !host.isEmpty();
    }

    @Override
    public String toString() {
      return "Invitations[claimUrl=" + claimUrl + "]";
    }
  }

  /**
   * Hachage des mots de passe (A2, B1).
   *
   * <ul>
   *   <li>{@code identity.password.bcrypt-cost} ({@code IDENTITY_BCRYPT_COST}) : coût bcrypt des
   *       nouveaux hashes, 13 comme Symfony (4 en test) ;
   *   <li>{@code identity.password.bcrypt-engine} ({@code IDENTITY_BCRYPT_ENGINE}) : {@code native}
   *       (défaut) = {@code crypt_rn} de libxcrypt ({@code libcrypt.so.1}) via FFM, à parité de
   *       latence avec PHP ; {@code java} = Spring Security BCrypt en Java pur (≈ 35 % plus lent),
   *       réservé au développement hors Linux (macOS n'a pas {@code libcrypt.so.1}). Moteur {@code
   *       native} choisi mais bibliothèque introuvable → le service refuse de démarrer. La JVM doit
   *       être lancée avec {@code --enable-native-access=ALL-UNNAMED}.
   * </ul>
   */
  public record Password(int bcryptCost, @DefaultValue("native") BcryptEngine bcryptEngine) {

    /** Moteur bcrypt (B1). */
    public enum BcryptEngine {
      /** Moteur natif : libxcrypt via FFM, en production (défaut). */
      NATIVE,
      /** Moteur Java pur : Spring Security BCrypt, pour le développement hors Linux. */
      JAVA
    }
  }

  /**
   * Inscription (P-ADR-2) ; les messages de refus nomment la variable, jamais sa valeur.
   *
   * @param mode {@code TASKORA_REGISTRATION} : {@code invitation} (défaut) ou {@code public}
   * @param secret {@code SIGNUP_INVITE_SECRET}, jamais dans {@link #toString()}
   */
  public record Registration(@Nullable String mode, @Nullable String secret) {

    private static final String INVITATION = "invitation";
    private static final String PUBLIC = "public";
    private static final int MIN_SECRET_LENGTH = 32;

    /**
     * Valide le mode et le secret.
     *
     * @throws IllegalStateException mode inconnu, secret absent en mode invitation ou trop court
     */
    public Registration {
      if (mode == null) {
        mode = INVITATION;
      }
      if (!INVITATION.equals(mode) && !PUBLIC.equals(mode)) {
        throw new IllegalStateException(
            "TASKORA_REGISTRATION doit valoir « invitation » ou « public ».");
      }
      if (secret == null || secret.isBlank()) {
        if (INVITATION.equals(mode)) {
          throw new IllegalStateException(
              "SIGNUP_INVITE_SECRET manque : posez SIGNUP_INVITE_SECRET (openssl rand -hex 32)"
                  + " ou TASKORA_REGISTRATION=public.");
        }
      } else if (secret.length() < MIN_SECRET_LENGTH) {
        throw new IllegalStateException(
            "SIGNUP_INVITE_SECRET doit compter au moins " + MIN_SECRET_LENGTH + " caractères.");
      }
    }

    /** Mode en vigueur. */
    public RegistrationMode effectiveMode() {
      return PUBLIC.equals(mode) ? RegistrationMode.PUBLIC : RegistrationMode.INVITATION;
    }

    /** Secret utilisable, ou vide (aucun lien). */
    String effectiveSecret() {
      String value = secret;
      return value == null || value.isBlank() ? "" : value;
    }

    @Override
    public String toString() {
      return "Registration[mode=" + mode + "]";
    }
  }

  /** Relais de l'outbox. */
  public record Outbox(Relay relay) {
    /** Relais planifié activable. */
    public record Relay(boolean enabled) {}
  }
}

package com.taskora.board.config;

import java.time.Duration;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propriétés {@code board.*} (B-ADR-12), alimentées par les variables d'environnement.
 *
 * <p>Correspondances :
 *
 * <ul>
 *   <li>{@code board.jwt.public-key-path} ← {@code JWT_PUBLIC_KEY_PATH} (jamais de clé privée ni de
 *       passphrase) ;
 *   <li>{@code board.legacy.schema} ← {@code LEGACY_SCHEMA} ({@code [a-z_]+}), {@code
 *       board.legacy.zone} ← {@code LEGACY_ZONE} ;
 *   <li>{@code board.internal.identity-to-board-secret} ← {@code INTERNAL_SECRET_IDENTITY_TO_BOARD}
 *       (U12 : non vide, sinon refus de démarrer) ; les adresses et secrets sortants sont dans
 *       {@link NotificationEndpointProperties} et {@link StorageEndpointProperties} ;
 *   <li>{@code board.outbox.relay.enabled}, {@code board.routing.marker} ← {@code
 *       BOARD_ROUTING_MARKER}, {@code board.purge.enabled} ← {@code BOARD_PURGE_ENABLED}.
 * </ul>
 *
 * <p>Validation au démarrage (A18, U12) : secret interne non vide ; schéma historique {@code
 * [a-z_]+}. Les messages nomment la variable, jamais sa valeur.
 *
 * @param jwt clé publique
 * @param legacy schéma et fuseau historiques
 * @param internal secrets internes par appelant
 * @param outbox relais
 * @param routing marqueur de routage
 * @param purge purge planifiée (T5)
 */
@ConfigurationProperties("board")
public record BoardProperties(
    Jwt jwt, Legacy legacy, Internal internal, Outbox outbox, Routing routing, Purge purge) {

  static final String IDENTITY_TO_BOARD = "INTERNAL_SECRET_IDENTITY_TO_BOARD";

  /** Refuse de démarrer sans secret interne ou avec un schéma historique non conforme. */
  public BoardProperties {
    if (internal == null) {
      throw new IllegalStateException(IDENTITY_TO_BOARD + " doit être défini et non vide.");
    }
    if (legacy != null && !legacy.schema().matches("[a-z_]+")) {
      throw new IllegalStateException("LEGACY_SCHEMA doit respecter [a-z_]+.");
    }
    if (purge == null) {
      purge = new Purge(false, null, null, null, null);
    }
  }

  /**
   * Clé publique des JWT.
   *
   * @param publicKeyPath chemin de {@code public.pem}
   */
  public record Jwt(String publicKeyPath) {}

  /**
   * Schéma et fuseau historiques.
   *
   * @param schema schéma ({@code taskora})
   * @param zone fuseau ({@code Europe/Paris})
   */
  public record Legacy(String schema, String zone) {}

  /**
   * Secrets internes par appelant (U12) ; jamais dans {@link #toString()}.
   *
   * @param identityToBoardSecret secret accepté sur {@code /internal/**}
   */
  public record Internal(String identityToBoardSecret) {

    /** Secret non vide, sinon refus de démarrer sans citer de valeur. */
    public Internal {
      if (blank(identityToBoardSecret)) {
        throw new IllegalStateException(IDENTITY_TO_BOARD + " doit être défini et non vide.");
      }
    }

    private static boolean blank(@Nullable String secret) {
      return secret == null || secret.isBlank();
    }

    @Override
    public String toString() {
      return "Internal[secrets masqués]";
    }
  }

  /**
   * Relais de l'outbox.
   *
   * @param relay relais planifié
   */
  public record Outbox(Relay relay) {
    /**
     * Relais planifié.
     *
     * @param enabled actif
     */
    public record Relay(boolean enabled) {}
  }

  /**
   * Marqueur {@code X-Taskora-Backend: board} (SC-BOARD-022).
   *
   * @param marker actif
   */
  public record Routing(boolean marker) {}

  /**
   * Purge planifiée (T5, B-ADR-17 point 5).
   *
   * @param enabled autorisation locale ({@code BOARD_PURGE_ENABLED}, inactive par défaut)
   * @param switchFile fichier d'amonts portant l'interrupteur ({@code BOARD_PURGE_SWITCH_FILE})
   * @param tick période du tic de lecture ({@code BOARD_PURGE_TICK}, 1 min)
   * @param firstDelay délai avant la première passe après l'activation ({@code
   *     BOARD_PURGE_FIRST_DELAY}, 5 min)
   * @param interval intervalle entre deux passes ({@code BOARD_PURGE_INTERVAL}, 6 h)
   */
  public record Purge(
      boolean enabled,
      @Nullable String switchFile,
      @Nullable Duration tick,
      @Nullable Duration firstDelay,
      @Nullable Duration interval) {

    static final String DEFAULT_SWITCH_FILE = "/run/taskora-switches/upstreams.conf";

    /**
     * Fichier d'amonts effectif.
     *
     * @return valeur configurée ou défaut
     */
    public String effectiveSwitchFile() {
      String file = switchFile;
      return file == null || file.isBlank() ? DEFAULT_SWITCH_FILE : file;
    }

    /**
     * Délai avant la première passe effectif.
     *
     * @return valeur configurée ou 5 min
     */
    public Duration effectiveFirstDelay() {
      Duration value = firstDelay;
      return value == null ? Duration.ofMinutes(5) : value;
    }

    /**
     * Intervalle effectif.
     *
     * @return valeur configurée ou 6 h
     */
    public Duration effectiveInterval() {
      Duration value = interval;
      return value == null ? Duration.ofHours(6) : value;
    }
  }
}

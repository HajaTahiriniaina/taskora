package com.taskora.gateway.domain.loginlimit;

import java.time.Clock;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Compteurs d'échecs de connexion (E9, G-ADR-14) : fenêtre glissante, par e-mail et par adresse IP,
 * en mémoire et bornés. Squelette de signatures (GT1) : à écrire par le lot GC2.
 */
public final class LoginLimiter {

  /**
   * Seuils.
   *
   * @param maxFailuresPerEmail échecs tolérés par e-mail dans la fenêtre
   * @param maxFailuresPerIp échecs tolérés par IP, {@code 0} = compteur coupé
   * @param window durée de la fenêtre glissante
   * @param maxCounters nombre maximal de compteurs gardés
   */
  public record Settings(
      int maxFailuresPerEmail, int maxFailuresPerIp, Duration window, int maxCounters) {}

  /** Réponse à une demande de place. */
  public sealed interface Decision {

    /**
     * La tentative peut atteindre identity.
     *
     * @param attempt place occupée, à rendre par une seule de ses méthodes
     */
    record Allowed(Attempt attempt) implements Decision {}

    /**
     * La limite est atteinte.
     *
     * @param retryAfter délai avant la prochaine tentative possible, positif
     */
    record Refused(Duration retryAfter) implements Decision {}
  }

  /** Tentative en cours : elle occupe une place jusqu'à son issue. */
  public interface Attempt {

    /** Identity a répondu 401 : l'échec est compté. */
    void failed();

    /** Connexion réussie : le compteur de l'e-mail est vidé, la place est rendue. */
    void succeeded();

    /** Toute autre issue : la place est rendue sans rien compter. */
    void released();
  }

  /**
   * Crée le compteur.
   *
   * @param clock horloge
   * @param settings seuils
   */
  public LoginLimiter(Clock clock, Settings settings) {
    throw new UnsupportedOperationException("GC2");
  }

  /**
   * Demande une place.
   *
   * @param email e-mail tel que reçu, ou null si le corps est illisible
   * @param ip adresse du client vue par nginx
   * @return la décision
   */
  public Decision tryAcquire(@Nullable String email, String ip) {
    throw new UnsupportedOperationException("GC2");
  }

  /** Vide tous les compteurs (limite coupée). */
  public void clear() {
    throw new UnsupportedOperationException("GC2");
  }

  /**
   * Nombre de compteurs en mémoire.
   *
   * @return compteurs d'e-mails et d'IP confondus
   */
  public int counters() {
    throw new UnsupportedOperationException("GC2");
  }
}

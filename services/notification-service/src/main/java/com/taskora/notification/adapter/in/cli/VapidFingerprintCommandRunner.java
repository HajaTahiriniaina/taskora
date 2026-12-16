package com.taskora.notification.adapter.in.cli;

import com.taskora.notification.domain.model.EndpointHash;
import java.io.PrintStream;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Mode {@code --notification.vapid-fingerprint} (N-ADR-12 point 7) : ni serveur web, ni base de
 * données, ni client Web Push. La configuration est validée par le point d'entrée (une paire
 * incohérente est refusée avec le message de {@code ConfigurationGuard}), puis deux lignes sont
 * écrites : {@code vapid.configured=<bool>} et {@code vapid.publicKey.sha256=<hex>} (SHA-256 des
 * octets UTF-8 de la chaîne configurée, vide si non configuré). Jamais la clé publique, jamais rien
 * de la clé privée ni du sujet.
 */
public final class VapidFingerprintCommandRunner {
  /** Argument qui demande le mode. */
  public static final String MODE_ARG = "--notification.vapid-fingerprint";

  private VapidFingerprintCommandRunner() {}

  /**
   * Partie publique de la configuration Web Push validée.
   *
   * @param configured les deux clés sont configurées
   * @param publicKey chaîne publique configurée, nulle si non configurée
   */
  public record Settings(boolean configured, @Nullable String publicKey) {}

  /** Configuration refusée : le message est celui de la validation, sans aucune valeur. */
  public static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Crée le refus.
     *
     * @param message message de la validation
     */
    public Refused(String message) {
      super(message);
    }
  }

  /**
   * Indique si le mode est demandé.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #MODE_ARG} est présent
   */
  public static boolean requested(String... args) {
    for (String arg : args) {
      if (MODE_ARG.equals(arg)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Exécute le mode.
   *
   * @param settings validation de la configuration ; lève {@link Refused} si elle est refusée
   * @param out sortie standard
   * @param err sortie d'erreur
   * @return code de sortie (0, ou 1 si la configuration est refusée)
   */
  public static int run(Supplier<Settings> settings, PrintStream out, PrintStream err) {
    try {
      Settings validated = settings.get();
      String publicKey = validated.publicKey();
      out.println("vapid.configured=" + validated.configured());
      out.println("vapid.publicKey.sha256=" + EndpointHash.of(publicKey == null ? "" : publicKey));
      out.flush();
      return 0;
    } catch (Refused e) {
      err.println(e.getMessage());
      return 1;
    } catch (RuntimeException e) {
      err.println(
          "notification.vapid-fingerprint : erreur technique ("
              + e.getClass().getSimpleName()
              + ")");
      return 1;
    }
  }
}

package com.taskora.gateway.domain.routing;

import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Amonts par famille (valeurs {@code host:port}) : le service Java de la famille par défaut, aucun
 * pour {@link Family#DEFAULT}.
 */
public final class UpstreamSettings {
  /** Ancien amont, que peut encore porter un fichier d'amonts : jamais pris. */
  private static final String REFUSED_HOST_PREFIX = "api:";

  private static final int REFUSED_PORT = 80;

  private static final int MAX_PORT = 65_535;
  private static final Pattern FORMAT = Pattern.compile("^[a-z0-9.-]+:[0-9]{1,5}$");

  private final Map<Family, String> values;

  private UpstreamSettings(Map<Family, String> values) {
    this.values = values;
  }

  /**
   * Réglages par défaut.
   *
   * @return chaque famille servie vaut son service Java
   */
  public static UpstreamSettings defaults() {
    Map<Family, String> values = new EnumMap<>(Family.class);
    for (Family family : Family.values()) {
      String service = javaService(family);
      if (service != null) {
        values.put(family, service);
      }
    }
    return new UpstreamSettings(values);
  }

  private static @Nullable String javaService(Family family) {
    return switch (family) {
      case IDENTITY -> "identity:8080";
      case BOARD_T1, BOARD_T2, BOARD_T3, BOARD_T4, BOARD_T5 -> "board:8080";
      case ATTACHMENT_T1, ATTACHMENT_T2, ATTACHMENT_T3, ATTACHMENT_T4 -> "attachment:8080";
      case NOTIFICATION_T1, NOTIFICATION_T2, NOTIFICATION_T3 -> "notification:8080";
      case IMPORT_T1, IMPORT_T2 -> "import:8080";
      case DEFAULT -> null;
    };
  }

  /**
   * Indique si une valeur, bien que lisible, ne doit jamais devenir un amont.
   *
   * @param hostPort valeur lue dans le fichier d'amonts
   * @return vrai pour l'hôte {@code api} avec un port qui vaut 80, quelle que soit son écriture
   *     ({@code api:80}, {@code api:080}, {@code api:0080}) ; faux pour une valeur hors format
   */
  public static boolean isRefused(String hostPort) {
    return isValidFormat(hostPort)
        && hostPort.startsWith(REFUSED_HOST_PREFIX)
        && port(hostPort) == REFUSED_PORT;
  }

  /**
   * Indique si une valeur respecte le format {@code ^[a-z0-9.-]+:[0-9]{1,5}$}.
   *
   * @param value valeur lue dans le fichier d'amonts
   * @return vrai si le format est respecté
   */
  public static boolean isValidFormat(String value) {
    return FORMAT.matcher(value).matches();
  }

  /**
   * Indique si le port d'une valeur au bon format est joignable.
   *
   * @param hostPort valeur au format {@code host:port}
   * @return vrai pour un port de 1 à 65535
   */
  public static boolean hasUsablePort(String hostPort) {
    int port = port(hostPort);
    return port >= 1 && port <= MAX_PORT;
  }

  /** Port d'une valeur au bon format : au plus 5 chiffres, sans débordement possible. */
  private static int port(String hostPort) {
    return Integer.parseInt(hostPort.substring(hostPort.lastIndexOf(':') + 1));
  }

  /**
   * Copie avec un amont remplacé.
   *
   * @param family famille concernée
   * @param hostPort valeur au bon format
   * @return de nouveaux réglages
   */
  public UpstreamSettings with(Family family, String hostPort) {
    Map<Family, String> copy = new EnumMap<>(Family.class);
    copy.putAll(values);
    copy.put(family, hostPort);
    return new UpstreamSettings(copy);
  }

  /**
   * Amont d'une famille.
   *
   * @param family famille
   * @return {@code host:port}, ou null pour {@link Family#DEFAULT}, qui n'a aucun amont
   */
  public @Nullable String hostPort(Family family) {
    return values.get(family);
  }
}

package com.taskora.gateway.domain.routing;

import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Amonts par famille (valeurs {@code host:port}), {@code api:80} par défaut. */
public final class UpstreamSettings {
  /** Amont par défaut : Symfony. */
  public static final String DEFAULT_HOST_PORT = "api:80";

  private static final int MAX_PORT = 65_535;
  private static final Pattern FORMAT = Pattern.compile("^[a-z0-9.-]+:[0-9]{1,5}$");

  private final Map<Family, String> values;

  private UpstreamSettings(Map<Family, String> values) {
    this.values = values;
  }

  /**
   * Réglages par défaut.
   *
   * @return tous les amonts valent {@code api:80}
   */
  public static UpstreamSettings defaults() {
    return new UpstreamSettings(new EnumMap<>(Family.class));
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
    int port = Integer.parseInt(hostPort.substring(hostPort.lastIndexOf(':') + 1));
    return port >= 1 && port <= MAX_PORT;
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
   * @return {@code host:port}, {@code api:80} si rien n'est réglé
   */
  public String hostPort(Family family) {
    return values.getOrDefault(family, DEFAULT_HOST_PORT);
  }
}

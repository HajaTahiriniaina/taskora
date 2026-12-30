package com.taskora.gateway.domain.routing;

import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Adresses fixes des services (valeurs {@code host:port}) : une par famille, aucune pour {@link
 * Family#DEFAULT}.
 */
public final class ServiceAddresses {
  private static final int MAX_PORT = 65_535;
  private static final Pattern FORMAT = Pattern.compile("^[a-z0-9.-]+:[0-9]{1,5}$");

  private final Map<Family, String> values;

  private ServiceAddresses(Map<Family, String> values) {
    this.values = values;
  }

  /**
   * Contrôle et retient les adresses.
   *
   * @param addresses adresse de chaque service, au format {@code host:port}
   * @return les adresses
   * @throws IllegalArgumentException si un service manque, si {@link Family#DEFAULT} a une adresse
   *     ou si une valeur est hors format ; le message nomme la famille, jamais la valeur
   */
  public static ServiceAddresses of(Map<Family, String> addresses) {
    if (addresses.containsKey(Family.DEFAULT)) {
      throw new IllegalArgumentException("DEFAULT n'est pas un service : aucune adresse attendue");
    }
    Map<Family, String> values = new EnumMap<>(Family.class);
    for (Family family : Family.values()) {
      if (family == Family.DEFAULT) {
        continue;
      }
      String value = addresses.get(family);
      if (value == null) {
        throw new IllegalArgumentException("Adresse du service " + family + " absente");
      }
      if (!FORMAT.matcher(value).matches()) {
        throw new IllegalArgumentException("Adresse du service " + family + " hors format");
      }
      values.put(family, value);
    }
    return new ServiceAddresses(values);
  }

  /**
   * Indique si le port d'une adresse est joignable.
   *
   * @param hostPort adresse au format {@code host:port}
   * @return vrai pour un port de 1 à 65535
   */
  public static boolean hasUsablePort(String hostPort) {
    // Au plus 5 chiffres (format contrôlé) : pas de débordement possible.
    int port = Integer.parseInt(hostPort.substring(hostPort.lastIndexOf(':') + 1));
    return port >= 1 && port <= MAX_PORT;
  }

  /**
   * Adresse du service d'une famille.
   *
   * @param family famille
   * @return {@code host:port}, ou null pour {@link Family#DEFAULT}, qui n'a aucun service
   */
  public @Nullable String hostPort(Family family) {
    return values.get(family);
  }
}

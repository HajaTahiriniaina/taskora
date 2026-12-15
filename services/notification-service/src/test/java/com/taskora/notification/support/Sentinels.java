package com.taskora.notification.support;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Valeurs sentinelles factices, générées à l'exécution (jamais de secret réel) : leur présence dans
 * une sortie ou un journal prouve une fuite (SC-NOTIF-017).
 */
public final class Sentinels {
  public static final String DB_PASSWORD = "sentinelle-mot-de-passe-" + hex(12);
  public static final String INTERNAL_SECRET = "sentinelle-secret-interne-" + hex(16);
  public static final EcKeys.VapidStrings VAPID = EcKeys.VapidStrings.generate();
  public static final String ENDPOINT_PATH = "sentinelle-chemin-" + hex(12);
  public static final String MESSAGE = "sentinelle-message-" + hex(12);
  public static final String SUBJECT = "mailto:sentinelle-" + hex(6) + "@exemple.test";

  private Sentinels() {}

  public static String hex(int bytes) {
    byte[] b = new byte[bytes];
    new SecureRandom().nextBytes(b);
    return HexFormat.of().formatHex(b);
  }

  /** Valeurs qui ne doivent apparaître dans aucune sortie. */
  public static List<String> secrets() {
    return List.of(DB_PASSWORD, INTERNAL_SECRET, VAPID.privateKey(), ENDPOINT_PATH, MESSAGE);
  }

  /** Environnement minimal valide de notification-service (N-ADR-7), base injoignable. */
  public static Map<String, String> baseEnv() {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("NOTIFICATION_DB_URL", "jdbc:mariadb://127.0.0.1:9/taskora");
    env.put("NOTIFICATION_DB_USER", "notification");
    env.put("NOTIFICATION_DB_PASSWORD", DB_PASSWORD);
    env.put("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", INTERNAL_SECRET);
    env.put("VAPID_PUBLIC_KEY", VAPID.publicKey());
    env.put("VAPID_PRIVATE_KEY", VAPID.privateKey());
    env.put("VAPID_SUBJECT", SUBJECT);
    env.put("LEGACY_ZONE", "Europe/Paris");
    return env;
  }
}

package com.taskora.imports.support;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Valeurs sentinelles factices, générées à l'exécution (jamais de secret réel) : leur présence dans
 * une sortie ou un journal prouve une fuite.
 */
public final class Sentinels {
  public static final String DB_PASSWORD = "sentinelle-mot-de-passe-" + hex(12);
  public static final String SECRET_TO_BOARD = "sentinelle-secret-board-" + hex(16);
  public static final String SECRET_TO_ATTACHMENT = "sentinelle-secret-attachment-" + hex(16);

  private Sentinels() {}

  public static String hex(int bytes) {
    byte[] b = new byte[bytes];
    new SecureRandom().nextBytes(b);
    return HexFormat.of().formatHex(b);
  }

  /** Valeurs qui ne doivent apparaître dans aucune sortie. */
  public static List<String> secrets() {
    return List.of(DB_PASSWORD, SECRET_TO_BOARD, SECRET_TO_ATTACHMENT);
  }

  /** Environnement minimal valide d'import-service (I-ADR-6), base injoignable. */
  public static Map<String, String> baseEnv() {
    Map<String, String> env = new LinkedHashMap<>();
    env.put("IMPORT_DB_URL", "jdbc:mariadb://127.0.0.1:9/taskora");
    env.put("IMPORT_DB_USER", "import");
    env.put("IMPORT_DB_PASSWORD", DB_PASSWORD);
    env.put("INTERNAL_SECRET_IMPORT_TO_BOARD", SECRET_TO_BOARD);
    env.put("INTERNAL_SECRET_IMPORT_TO_ATTACHMENT", SECRET_TO_ATTACHMENT);
    env.put("BOARD_INTERNAL_URL", "http://web:8088");
    env.put("ATTACHMENT_INTERNAL_URL", "http://web:8088");
    env.put("LEGACY_ZONE", "Europe/Paris");
    return env;
  }
}

package com.taskora.attachment.support;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Valeurs sentinelles factices, générées à l'exécution (jamais de secret réel) : leur présence dans
 * une sortie ou un journal prouve une fuite (SC-ATTACH-028).
 */
public final class Sentinels {
  public static final String AWS_KEY_ID = "AKIASENTINELLE" + hex(4).toUpperCase();
  public static final String AWS_SECRET = "sentinelle-secret-aws-" + hex(16);
  public static final String INTERNAL_SECRET = "sentinelle-secret-interne-" + hex(16);
  public static final String DB_PASSWORD = "sentinelle-mot-de-passe-" + hex(12);
  public static final String BUCKET = "bucket-sentinelle-" + hex(4);
  public static final String SIGNATURE = "sentinellesignature" + hex(16);
  public static final String TOKEN = "sentinelle-jeton-" + hex(12);
  public static final String FILE_NAME = "Nom-Sentinelle-" + hex(6) + ".pdf";

  private Sentinels() {}

  public static String hex(int bytes) {
    byte[] b = new byte[bytes];
    new SecureRandom().nextBytes(b);
    return HexFormat.of().formatHex(b);
  }

  /** Valeurs qui ne doivent apparaître dans aucune sortie. */
  public static List<String> secrets() {
    return List.of(AWS_KEY_ID, AWS_SECRET, INTERNAL_SECRET, DB_PASSWORD, SIGNATURE, TOKEN);
  }

  /** Environnement minimal valide d'attachment-service (A-ATT-7), pilote local. */
  public static Map<String, String> baseEnv(String localDir) {
    Map<String, String> env = new LinkedHashMap<>();
    // Base injoignable : le contrôle du stockage et les refus de configuration ne doivent pas s'y
    // connecter.
    env.put("ATTACHMENT_DB_URL", "jdbc:mariadb://127.0.0.1:9/taskora");
    env.put("ATTACHMENT_DB_USER", "attachment");
    env.put("ATTACHMENT_DB_PASSWORD", DB_PASSWORD);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", INTERNAL_SECRET);
    env.put("STORAGE_DRIVER", "local");
    env.put("ATTACHMENT_LOCAL_DIR", localDir);
    env.put("LEGACY_ZONE", "Europe/Paris");
    env.put("ATTACHMENT_UPLOAD_CONCURRENCY", "1");
    return env;
  }
}

package com.taskora.gateway.support;

import com.taskora.gateway.domain.routing.Family;
import java.util.Locale;

/**
 * Adresses des services Java attendues par défaut (phase 8, lot R2), écrites à la main : elles ne
 * viennent pas de l'implémentation.
 */
public final class JavaServices {
  private JavaServices() {}

  /** Service Java d'une clé d'amont, par exemple BOARD_T2_UPSTREAM → board:8080. */
  public static String forKey(String key) {
    String service = key.substring(0, key.indexOf('_')).toLowerCase(Locale.ROOT);
    return switch (service) {
      case "identity" -> "identity:8080";
      case "board" -> "board:8080";
      case "attachment" -> "attachment:8080";
      case "notification" -> "notification:8080";
      case "import" -> "import:8080";
      default -> throw new IllegalArgumentException("famille sans service : " + key);
    };
  }

  /** Famille d'une clé d'amont, par exemple BOARD_T2_UPSTREAM → BOARD_T2. */
  public static Family family(String key) {
    return Family.valueOf(key.replace("_UPSTREAM", ""));
  }
}

package com.taskora.gateway.support;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Les deux formats du fichier d'amonts, écrits à la main comme {@code taskora-upstream render} :
 * l'ancien (une ligne par tranche) et le nouveau (quatre lignes).
 */
public final class UpstreamsFiles {
  /** Variables des clés par tranche de l'ancien format, dans l'ordre du script. */
  public static final List<String> SLICE_VARIABLES =
      List.of(
          "upstream_identity",
          "upstream_board_t1",
          "upstream_board_t2",
          "upstream_board_t3",
          "upstream_board_t4",
          "upstream_board_t5",
          "upstream_attachment_t1",
          "upstream_attachment_t2",
          "upstream_attachment_t3",
          "upstream_attachment_t4",
          "upstream_notification_t1",
          "upstream_notification_t2",
          "upstream_notification_t3",
          "upstream_import_t1",
          "upstream_import_t2");

  private static final String HEADER = "# Géré par taskora-upstream (fixture de test)\n";

  private UpstreamsFiles() {}

  /** Ligne {@code map} lisible, sans fin de ligne. */
  public static String line(String variable, String value) {
    return "map \"\" $" + variable + " { default \"" + value + "\"; }";
  }

  /** Valeur qu'écrit le script pour une variable de tranche : le service de sa famille. */
  public static String serviceOf(String sliceVariable) {
    return sliceVariable.split("_")[1] + ":8080";
  }

  /** Nouveau format, avec la valeur donnée de {@code GATEWAY_LOGIN_LIMIT}. */
  public static String newFormat(String loginLimit) {
    return HEADER
        + line("identity_write_freeze", "off")
        + "\n"
        + line("trash_purge_owner", "board")
        + "\n"
        + line("upstream_api_gateway", "gateway:8080")
        + "\n"
        + line("gateway_login_limit", loginLimit)
        + "\n";
  }

  /** Ancien format, chaque tranche sur le service de sa famille. */
  public static String oldFormat(String loginLimit) {
    return oldFormat(loginLimit, variable -> line(variable, serviceOf(variable)));
  }

  /**
   * Ancien format.
   *
   * @param loginLimit valeur de {@code GATEWAY_LOGIN_LIMIT}
   * @param sliceLine ligne écrite pour chaque variable de tranche ; vide : ligne absente
   */
  public static String oldFormat(String loginLimit, UnaryOperator<String> sliceLine) {
    StringBuilder slices = new StringBuilder();
    for (String variable : SLICE_VARIABLES) {
      String line = sliceLine.apply(variable);
      if (!line.isEmpty()) {
        slices.append(line).append('\n');
      }
    }
    return HEADER + slices + newFormat(loginLimit).substring(HEADER.length());
  }

  /** Remplace la ligne d'une variable par une autre (vide : ligne retirée). */
  public static String withLine(String content, String variable, String line) {
    if (!content.contains("$" + variable + " ")) {
      throw new IllegalArgumentException("ligne absente : " + variable);
    }
    return content
        .lines()
        .map(l -> l.contains("$" + variable + " ") ? line : l)
        .reduce("", (a, b) -> a + b + "\n");
  }
}

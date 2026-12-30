package com.taskora.gateway.domain.routing;

/**
 * Familles de routes (une clé d'amont par famille, G-ADR-4). Dans le fichier d'amonts, la variable
 * est {@code upstream_} suivi du nom de la famille en minuscules. {@link #DEFAULT} regroupe les
 * routes sans service : ni clé, ni amont, la gateway répond elle-même.
 */
public enum Family {
  IDENTITY,
  BOARD_T1,
  BOARD_T2,
  BOARD_T3,
  BOARD_T4,
  BOARD_T5,
  ATTACHMENT_T1,
  ATTACHMENT_T2,
  ATTACHMENT_T3,
  ATTACHMENT_T4,
  NOTIFICATION_T1,
  NOTIFICATION_T2,
  NOTIFICATION_T3,
  IMPORT_T1,
  IMPORT_T2,
  DEFAULT;

  /**
   * Nom de la clé de {@code taskora-upstream}, utilisé dans les journaux.
   *
   * @return par exemple {@code BOARD_T1_UPSTREAM}
   */
  public String key() {
    return name() + "_UPSTREAM";
  }

  /**
   * Nom de la variable nginx du fichier d'amonts.
   *
   * @return par exemple {@code upstream_board_t1}
   */
  public String nginxVariable() {
    return "upstream_" + name().toLowerCase(java.util.Locale.ROOT);
  }
}

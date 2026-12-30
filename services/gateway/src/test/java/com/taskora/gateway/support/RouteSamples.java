package com.taskora.gateway.support;

import java.util.Map;

/**
 * Une route publique par clé d'amont, écrite à la main. ATTACHMENT_T4 et NOTIFICATION_T3 n'en ont
 * pas.
 */
public final class RouteSamples {
  public static final Map<String, String> BY_KEY =
      Map.ofEntries(
          Map.entry("IDENTITY_UPSTREAM", "GET /api/me"),
          Map.entry("BOARD_T1_UPSTREAM", "GET /api/boards"),
          Map.entry("BOARD_T2_UPSTREAM", "GET /api/cards/1"),
          Map.entry("BOARD_T3_UPSTREAM", "PATCH /api/labels/1"),
          Map.entry("BOARD_T4_UPSTREAM", "DELETE /api/comments/1"),
          Map.entry("BOARD_T5_UPSTREAM", "DELETE /api/trash/cards/1"),
          Map.entry("ATTACHMENT_T1_UPSTREAM", "GET /api/attachments/1/content"),
          Map.entry("ATTACHMENT_T2_UPSTREAM", "POST /api/uploads"),
          Map.entry("ATTACHMENT_T3_UPSTREAM", "GET /api/attachments/1/preview"),
          Map.entry("NOTIFICATION_T1_UPSTREAM", "GET /api/notifications"),
          Map.entry("NOTIFICATION_T2_UPSTREAM", "GET /api/push"),
          Map.entry("IMPORT_T1_UPSTREAM", "POST /api/import/trello"),
          Map.entry("IMPORT_T2_UPSTREAM", "GET /api/boards/1/trello-files"));

  private RouteSamples() {}
}

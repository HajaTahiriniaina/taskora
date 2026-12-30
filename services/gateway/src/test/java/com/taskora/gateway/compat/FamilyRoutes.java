package com.taskora.gateway.compat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chaque route de chaque famille de {@code frontend/nginx.conf}, et ses voisines sans service,
 * écrites à la main. {@code GatewayMirrorScopeTest} les confronte sans pile à la table de routage
 * et à nginx.conf ; {@code GatewayRoutingCompatTest} les joue sur la pile.
 */
final class FamilyRoutes {
  static final Map<String, List<String>> BY_KEY = byKey();

  /** Routes d'identity en POST seul ({@code /api/me} est contrôlée à part). */
  static final List<String> IDENTITY_POST_ONLY = List.of("/api/auth/register", "/api/auth/login");

  static final List<String> NEIGHBOURS =
      List.of(
          "/api/me/x",
          "/api/boardsX",
          "/api/boards/",
          "/api/cards/{card}/move/x",
          "/api/labels/999999999/x",
          "/api/comments/999999999/x",
          "/api/trash/users/1",
          "/api/attachments/{attachment}/contentX",
          "/api/attachments/{attachment}/previewX",
          "/api/uploadsX",
          "/api/notificationsX",
          "/api/pushX",
          "/api/import",
          "/api/import/trelloX",
          "/api/boards/{board}/trello-filesX",
          "/api/boards/{board}/trello-files/x",
          "/api/internal/notifications",
          "/api/internal/storage/inspect",
          "/api/route-inconnue");

  private FamilyRoutes() {}

  static String fill(String path, int board, int list, int card, int attachment) {
    return path.replace("{board}", String.valueOf(board))
        .replace("{list}", String.valueOf(list))
        .replace("{card}", String.valueOf(card))
        .replace("{attachment}", String.valueOf(attachment));
  }

  private static Map<String, List<String>> byKey() {
    Map<String, List<String>> routes = new LinkedHashMap<>();
    routes.put(
        "BOARD_T1_UPSTREAM",
        List.of(
            "/api/boards",
            "/api/boards/{board}",
            "/api/boards/{board}/favorite",
            "/api/boards/{board}/members",
            "/api/boards/{board}/members/999999999",
            "/api/boards/{board}/invitations/999999999",
            "/api/trash/boards",
            "/api/trash/boards/999999999/restore"));
    routes.put(
        "BOARD_T2_UPSTREAM",
        List.of(
            "/api/boards/{board}/lists",
            "/api/boards/{board}/lists/reorder",
            "/api/boards/{board}/cards",
            "/api/boards/{board}/archived",
            "/api/boards/{board}/archived-lists",
            "/api/boards/{board}/trash",
            "/api/lists/{list}",
            "/api/lists/{list}/cards",
            "/api/lists/{list}/archive",
            "/api/lists/{list}/restore",
            "/api/cards/{card}",
            "/api/cards/{card}/move",
            "/api/cards/{card}/archive",
            "/api/cards/{card}/restore",
            "/api/cards/{card}/assignees",
            "/api/cards/{card}/activity",
            "/api/trash/cards/999999999/restore",
            "/api/trash/lists/999999999/restore"));
    routes.put(
        "BOARD_T3_UPSTREAM",
        List.of(
            "/api/boards/{board}/labels",
            "/api/boards/{board}/custom-fields",
            "/api/labels/999999999",
            "/api/custom-fields/999999999",
            "/api/cards/{card}/custom-fields/999999999",
            "/api/cards/{card}/checklist",
            "/api/checklist/999999999"));
    routes.put(
        "BOARD_T4_UPSTREAM", List.of("/api/cards/{card}/comments", "/api/comments/999999999"));
    routes.put(
        "BOARD_T5_UPSTREAM",
        List.of(
            "/api/trash/cards/999999999",
            "/api/trash/lists/999999999",
            "/api/trash/boards/999999999"));
    routes.put("ATTACHMENT_T1_UPSTREAM", List.of("/api/attachments/{attachment}/content"));
    routes.put(
        "ATTACHMENT_T2_UPSTREAM",
        List.of("/api/cards/{card}/attachments", "/api/attachments/{attachment}", "/api/uploads"));
    routes.put("ATTACHMENT_T3_UPSTREAM", List.of("/api/attachments/{attachment}/preview"));
    routes.put(
        "NOTIFICATION_T1_UPSTREAM",
        List.of(
            "/api/notifications",
            "/api/notifications/",
            "/api/notifications/unread-count",
            "/api/notifications/read-all",
            "/api/notifications/999999999",
            "/api/notifications/999999999/read"));
    routes.put(
        "NOTIFICATION_T2_UPSTREAM",
        List.of(
            "/api/push",
            "/api/push/",
            "/api/push/subscriptions",
            "/api/push/test",
            "/api/push/devices/999999999"));
    routes.put("IMPORT_T1_UPSTREAM", List.of("/api/import/trello", "/api/import/trello/check"));
    routes.put(
        "IMPORT_T2_UPSTREAM",
        List.of(
            "/api/boards/{board}/trello-files",
            "/api/boards/{board}/trello-files/transfer",
            "/api/boards/{board}/trello-files/retry"));
    return routes;
  }
}

package com.taskora.gateway.compat;

import java.util.ArrayList;
import java.util.List;

/**
 * Chaque route de chaque groupe de {@code frontend/nginx.conf}, et ses voisines sans service,
 * écrites à la main. {@code GatewayMirrorScopeTest} les confronte sans pile à la table de routage
 * et à nginx.conf ; {@code GatewayRoutingCompatTest} les joue sur la pile.
 */
final class FamilyRoutes {
  /** Groupe de routes publiques : nom, service attendu, chemins. */
  record Group(String name, String service, List<String> paths) {}

  /** Les treize groupes, identity comprise. */
  static final List<Group> GROUPS = groups();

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

  private static List<Group> groups() {
    List<Group> groups = new ArrayList<>();
    groups.add(
        new Group(
            "identité", "IDENTITY", List.of("/api/me", "/api/auth/register", "/api/auth/login")));
    groups.add(
        new Group(
            "tableaux",
            "BOARD",
            List.of(
                "/api/boards",
                "/api/boards/{board}",
                "/api/boards/{board}/favorite",
                "/api/boards/{board}/members",
                "/api/boards/{board}/members/999999999",
                "/api/boards/{board}/invitations/999999999",
                "/api/trash/boards",
                "/api/trash/boards/999999999/restore")));
    groups.add(
        new Group(
            "cartes",
            "BOARD",
            List.of(
                "/api/boards/{board}/lists",
                "/api/boards/{board}/lists/reorder",
                "/api/boards/{board}/cards",
                "/api/boards/{board}/archived",
                "/api/boards/{board}/archived-lists",
                "/api/boards/{board}/trash",
                "/api/boards/{board}/snapshot",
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
                "/api/trash/lists/999999999/restore")));
    groups.add(
        new Group(
            "étiquettes",
            "BOARD",
            List.of(
                "/api/boards/{board}/labels",
                "/api/boards/{board}/custom-fields",
                "/api/labels/999999999",
                "/api/custom-fields/999999999",
                "/api/cards/{card}/custom-fields/999999999",
                "/api/cards/{card}/checklist",
                "/api/checklist/999999999")));
    groups.add(
        new Group(
            "commentaires",
            "BOARD",
            List.of("/api/cards/{card}/comments", "/api/comments/999999999")));
    groups.add(
        new Group(
            "corbeille",
            "BOARD",
            List.of(
                "/api/trash/cards/999999999",
                "/api/trash/lists/999999999",
                "/api/trash/boards/999999999")));
    groups.add(
        new Group("contenu", "ATTACHMENT", List.of("/api/attachments/{attachment}/content")));
    groups.add(
        new Group(
            "pièces jointes",
            "ATTACHMENT",
            List.of(
                "/api/cards/{card}/attachments", "/api/attachments/{attachment}", "/api/uploads")));
    groups.add(new Group("aperçu", "ATTACHMENT", List.of("/api/attachments/{attachment}/preview")));
    groups.add(
        new Group(
            "notifications",
            "NOTIFICATION",
            List.of(
                "/api/notifications",
                "/api/notifications/",
                "/api/notifications/unread-count",
                "/api/notifications/read-all",
                "/api/notifications/999999999",
                "/api/notifications/999999999/read")));
    groups.add(
        new Group(
            "push",
            "NOTIFICATION",
            List.of(
                "/api/push",
                "/api/push/",
                "/api/push/subscriptions",
                "/api/push/test",
                "/api/push/devices/999999999")));
    groups.add(
        new Group("import", "IMPORT", List.of("/api/import/trello", "/api/import/trello/check")));
    groups.add(
        new Group(
            "fichiers Trello",
            "IMPORT",
            List.of(
                "/api/boards/{board}/trello-files",
                "/api/boards/{board}/trello-files/transfer",
                "/api/boards/{board}/trello-files/retry")));
    return List.copyOf(groups);
  }

  /** Les groupes servis hors identity, dont les routes répondent toutes à GET avec un marqueur. */
  static List<Group> markedGroups() {
    return GROUPS.stream().filter(g -> !"IDENTITY".equals(g.service())).toList();
  }

  /** Groupe d'un chemin (identifiants quelconques, repères compris), ou null. */
  static String groupOf(String path) {
    String bare = path.split("\\?")[0];
    return GROUPS.stream()
        .filter(g -> g.paths().stream().anyMatch(p -> bare.matches(regex(p))))
        .map(Group::name)
        .findFirst()
        .orElse(null);
  }

  /** Expression d'un chemin de la liste : repères et identifiant 999999999 valent un segment. */
  static String regex(String path) {
    return path.replaceAll("\\{[a-z]+}|999999999", "[^/ ]+");
  }
}

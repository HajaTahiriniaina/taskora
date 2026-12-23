package com.taskora.gateway.domain.routing;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Table de routage de {@code frontend/nginx.conf} (G-ADR-4), dans l'ordre de priorité de nginx :
 * correspondance exacte, expressions régulières dans l'ordre du fichier, puis plus long préfixe
 * ({@code /api/auth/} puis {@code /api/}). Le chemin comparé est {@code $uri} : décodé et
 * normalisé.
 */
public final class RouteTable {
  private record Rule(Pattern pattern, Family family) {}

  private static final String EXACT_ME = "/api/me";
  private static final String AUTH_PREFIX = "/api/auth/";

  private static final List<Rule> REGEXES =
      List.of(
          rule(
              "^/api/(?:boards|boards/[^/]+|boards/[^/]+/(?:favorite|members)"
                  + "|boards/[^/]+/members/[^/]+|boards/[^/]+/invitations/[^/]+|trash/boards"
                  + "|trash/boards/[^/]+/restore)$",
              Family.BOARD_T1),
          rule(
              "^/api/(?:boards/[^/]+/(?:lists|lists/reorder|cards|archived|archived-lists|trash)"
                  + "|lists/[^/]+(?:/(?:cards|archive|restore))?|cards/[^/]+"
                  + "|cards/[^/]+/(?:move|archive|restore|assignees|activity)"
                  + "|trash/(?:cards|lists)/[^/]+/restore)$",
              Family.BOARD_T2),
          rule(
              "^/api/(?:boards/[^/]+/(?:labels|custom-fields)|labels/[^/]+|custom-fields/[^/]+"
                  + "|cards/[^/]+/custom-fields/[^/]+|cards/[^/]+/checklist|checklist/[^/]+)$",
              Family.BOARD_T3),
          rule("^/api/(?:cards/[^/]+/comments|comments/[^/]+)$", Family.BOARD_T4),
          rule("^/api/trash/(?:cards|lists|boards)/[^/]+$", Family.BOARD_T5),
          rule("^/api/attachments/[^/]+/content$", Family.ATTACHMENT_T1),
          rule(
              "^/api/(?:cards/[^/]+/attachments|attachments/[^/]+|uploads)$", Family.ATTACHMENT_T2),
          rule("^/api/attachments/[^/]+/preview$", Family.ATTACHMENT_T3),
          rule("^/api/import/trello(/check)?$", Family.IMPORT_T1),
          rule("^/api/boards/[^/]+/trello-files(?:/(?:transfer|retry))?$", Family.IMPORT_T2),
          rule("^/api/notifications(/.*)?$", Family.NOTIFICATION_T1),
          rule("^/api/push(/.*)?$", Family.NOTIFICATION_T2));

  private RouteTable() {}

  private static Rule rule(String regex, Family family) {
    return new Rule(Pattern.compile(regex), family);
  }

  /**
   * Famille d'une requête.
   *
   * @param method méthode HTTP en majuscules
   * @param rawPath chemin brut (sans chaîne de requête)
   * @return la famille ; {@link Family#DEFAULT} si aucun emplacement de tranche ne correspond
   */
  public static Family resolve(String method, String rawPath) {
    String path = RequestPath.decodedNormalized(rawPath);
    if (EXACT_ME.equals(path)) {
      return Family.IDENTITY;
    }
    for (Rule rule : REGEXES) {
      if (rule.pattern().matcher(path).find()) {
        return rule.family() == Family.ATTACHMENT_T1 && !isReadMethod(method)
            ? Family.DEFAULT
            : rule.family();
      }
    }
    return path.startsWith(AUTH_PREFIX) ? Family.IDENTITY : Family.DEFAULT;
  }

  /** Sur {@code /content}, seules GET et HEAD suivent l'amont de T1 (A-ATT-18). */
  private static boolean isReadMethod(String method) {
    return "GET".equals(method) || "HEAD".equals(method);
  }
}

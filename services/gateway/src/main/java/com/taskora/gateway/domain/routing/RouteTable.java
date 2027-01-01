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
              Family.BOARD),
          rule(
              "^/api/(?:boards/[^/]+/(?:lists|lists/reorder|cards|archived|archived-lists|trash"
                  + "|snapshot)"
                  + "|lists/[^/]+(?:/(?:cards|archive|restore))?|cards/[^/]+"
                  + "|cards/[^/]+/(?:move|archive|restore|assignees|activity)"
                  + "|trash/(?:cards|lists)/[^/]+/restore)$",
              Family.BOARD),
          rule(
              "^/api/(?:boards/[^/]+/(?:labels|custom-fields)|labels/[^/]+|custom-fields/[^/]+"
                  + "|cards/[^/]+/custom-fields/[^/]+|cards/[^/]+/checklist|checklist/[^/]+)$",
              Family.BOARD),
          rule("^/api/(?:cards/[^/]+/comments|comments/[^/]+)$", Family.BOARD),
          rule("^/api/trash/(?:cards|lists|boards)/[^/]+$", Family.BOARD),
          rule("^/api/attachments/[^/]+/content$", Family.ATTACHMENT),
          rule("^/api/(?:cards/[^/]+/attachments|attachments/[^/]+|uploads)$", Family.ATTACHMENT),
          rule("^/api/attachments/[^/]+/preview$", Family.ATTACHMENT),
          rule("^/api/import/trello(/check)?$", Family.IMPORT),
          rule("^/api/boards/[^/]+/trello-files(?:/(?:transfer|retry))?$", Family.IMPORT),
          rule("^/api/notifications(/.*)?$", Family.NOTIFICATION),
          rule("^/api/push(/.*)?$", Family.NOTIFICATION));

  private RouteTable() {}

  private static Rule rule(String regex, Family family) {
    return new Rule(Pattern.compile(regex), family);
  }

  /**
   * Famille d'une requête.
   *
   * @param method méthode HTTP en majuscules (aucun emplacement ne la distingue)
   * @param rawPath chemin brut (sans chaîne de requête)
   * @return la famille ; {@link Family#DEFAULT} si aucun emplacement de service ne correspond
   */
  public static Family resolve(String method, String rawPath) {
    String path = RequestPath.decodedNormalized(rawPath);
    if (EXACT_ME.equals(path)) {
      return Family.IDENTITY;
    }
    for (Rule rule : REGEXES) {
      if (rule.pattern().matcher(path).find()) {
        return rule.family();
      }
    }
    return path.startsWith(AUTH_PREFIX) ? Family.IDENTITY : Family.DEFAULT;
  }
}

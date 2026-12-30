package com.taskora.gateway.support;

import java.util.List;

/**
 * Une route publique par groupe de routes de nginx.conf, écrite à la main, avec le service qui la
 * sert. Les treize groupes restent distincts : la table route → service se vérifie route par route.
 */
public final class RouteSamples {
  /** Échantillon : groupe, service attendu, « MÉTHODE /chemin ». */
  public record Sample(String group, String service, String request) {
    public String method() {
      return request.split(" ")[0];
    }

    public String path() {
      return request.split(" ")[1];
    }
  }

  public static final List<Sample> ALL =
      List.of(
          new Sample("identité", "IDENTITY", "GET /api/me"),
          new Sample("tableaux", "BOARD", "GET /api/boards"),
          new Sample("cartes", "BOARD", "GET /api/cards/1"),
          new Sample("étiquettes", "BOARD", "PATCH /api/labels/1"),
          new Sample("commentaires", "BOARD", "DELETE /api/comments/1"),
          new Sample("corbeille", "BOARD", "DELETE /api/trash/cards/1"),
          new Sample("contenu", "ATTACHMENT", "GET /api/attachments/1/content"),
          new Sample("pièces jointes", "ATTACHMENT", "POST /api/uploads"),
          new Sample("aperçu", "ATTACHMENT", "GET /api/attachments/1/preview"),
          new Sample("notifications", "NOTIFICATION", "GET /api/notifications"),
          new Sample("push", "NOTIFICATION", "GET /api/push"),
          new Sample("import", "IMPORT", "POST /api/import/trello"),
          new Sample("fichiers Trello", "IMPORT", "GET /api/boards/1/trello-files"));

  private RouteSamples() {}
}

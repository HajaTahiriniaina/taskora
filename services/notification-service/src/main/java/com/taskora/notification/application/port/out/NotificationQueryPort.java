package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.model.NotificationRow;
import java.util.List;
import java.util.Optional;

/**
 * Lecture de {@code taskora.notification} (N-ADR-2 point 2) : requêtes exactes, paramètres liés,
 * aucune lecture de la corbeille ni de {@code board_member}, aucun cache.
 */
public interface NotificationQueryPort {

  /**
   * Les plus récentes du compte, {@code created_at DESC, id DESC}, avec le tableau et l'acteur (une
   * requête, aucun N+1).
   *
   * @param userId destinataire
   * @param limit nombre maximal (40)
   * @return lignes
   */
  List<NotificationRow> latest(long userId, int limit);

  /**
   * Nombre de non lues du compte (une requête, index {@code (recipient_id, is_read)}).
   *
   * @param userId destinataire
   * @return nombre
   */
  long countUnread(long userId);

  /**
   * Une notification du compte (même requête que la liste, restreinte à {@code id} et {@code
   * recipient_id}).
   *
   * @param notificationId identifiant
   * @param userId destinataire
   * @return ligne, ou vide si inexistante ou d'un autre
   */
  Optional<NotificationRow> findOwn(int notificationId, long userId);
}

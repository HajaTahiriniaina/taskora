package com.taskora.identity.application.port.out;

import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.RefreshSession;
import com.taskora.identity.domain.model.UserId;
import java.time.Instant;
import java.util.Optional;

/**
 * Stockage des sessions mobiles. Ordre des verrous, partout : compte, puis session, puis jetons.
 */
public interface RefreshSessionRepositoryPort {
  /**
   * Session d'un jeton, et son compte (à verrouiller d'abord).
   *
   * @param sessionId identifiant de la session
   * @param userId compte
   */
  record SessionRef(long sessionId, UserId userId) {}

  /**
   * Cherche la session d'un jeton, même remplacé ou annulé ; sans verrou, hors transaction.
   *
   * @param token empreinte du jeton
   * @return session, ou vide si le jeton est inconnu
   */
  Optional<SessionRef> findByToken(Fingerprint token);

  /**
   * Lit une session et la verrouille jusqu'à la fin de la transaction.
   *
   * @param sessionId identifiant
   * @return session, ou vide si elle a disparu
   */
  Optional<RefreshSession> lock(long sessionId);

  /**
   * Enregistre une session ouverte et son jeton.
   *
   * @param session session
   */
  void insert(RefreshSession session);

  /**
   * Enregistre un renouvellement : nouvel état et nouveau jeton valable.
   *
   * @param sessionId identifiant, verrouillé
   * @param session nouvel état
   */
  void rotate(long sessionId, RefreshSession session);

  /**
   * Révoque une session ; sans effet si elle l'est déjà.
   *
   * @param sessionId identifiant
   * @param now instant
   */
  void revoke(long sessionId, Instant now);

  /**
   * Révoque toutes les sessions d'un compte, dans la transaction qui change son mot de passe.
   *
   * @param userId compte, dont la ligne est déjà verrouillée
   * @param now instant
   */
  void revokeAll(UserId userId, Instant now);

  /**
   * Efface un lot de sessions finies, et leurs jetons ; saute celles qui sont verrouillées.
   *
   * @param before fin strictement antérieure à cet instant
   * @param limit taille du lot
   * @return nombre de sessions effacées
   */
  int purgeEndedBefore(Instant before, int limit);
}

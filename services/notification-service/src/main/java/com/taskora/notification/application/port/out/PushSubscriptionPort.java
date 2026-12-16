package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.model.DeviceRow;
import com.taskora.notification.domain.push.PushTarget;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Accès à {@code taskora.push_subscription} (N-ADR-2 point 2, N-ADR-12). */
public interface PushSubscriptionPort {

  /**
   * Abonnement de l'empreinte appartenant au compte.
   *
   * @param endpointHash SHA-256 de l'endpoint
   * @param userId compte courant
   * @return cible d'envoi, vide si inconnue ou d'un autre compte
   */
  Optional<PushTarget> findTarget(String endpointHash, long userId);

  /**
   * Appareils du compte, {@code created_at DESC, id DESC} : une seule requête.
   *
   * @param userId compte courant
   * @return appareils
   */
  List<DeviceRow> devices(long userId);

  /**
   * Rattache l'abonnement connu au compte et met à jour clés et libellé.
   *
   * @param endpointHash empreinte
   * @param userId compte courant
   * @param p256dh clé
   * @param auth secret
   * @param device libellé
   * @return vrai si une ligne a été trouvée
   */
  boolean reattach(
      String endpointHash, long userId, String p256dh, String auth, @Nullable String device);

  /**
   * Insère un nouvel abonnement.
   *
   * @param userId compte courant
   * @param endpoint endpoint
   * @param endpointHash empreinte
   * @param p256dh clé
   * @param auth secret
   * @param device libellé
   * @param now heure murale de Paris
   * @return faux si l'empreinte existe déjà (insertion concurrente validée entre-temps)
   */
  boolean insert(
      long userId,
      String endpoint,
      String endpointHash,
      String p256dh,
      String auth,
      @Nullable String device,
      LocalDateTime now);

  /**
   * Identifiant de l'abonnement de l'empreinte.
   *
   * @param endpointHash empreinte
   * @return identifiant
   * @throws IllegalStateException aucune ligne
   */
  int idOf(String endpointHash);

  /**
   * Supprime l'abonnement de l'empreinte s'il appartient au compte.
   *
   * @param endpointHash empreinte
   * @param userId compte courant
   */
  void deleteOwned(String endpointHash, long userId);

  /**
   * Retire un appareil du compte.
   *
   * @param id identifiant
   * @param userId compte courant
   * @return vrai si une ligne a été supprimée
   */
  boolean deleteDevice(int id, long userId);

  /**
   * Rapport d'un envoi réussi, par identifiant (0 ligne = succès).
   *
   * @param id identifiant
   * @param now heure murale de Paris
   */
  void recordSuccess(long id, LocalDateTime now);

  /**
   * Supprime un abonnement expiré, par identifiant (0 ligne = succès).
   *
   * @param id identifiant
   */
  void delete(long id);
}

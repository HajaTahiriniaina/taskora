package com.taskora.notification.domain.push;

/**
 * Appareil visé par un envoi. {@code toString()} sans aucune valeur (SC-NOTIF-017).
 *
 * @param id identifiant de l'abonnement
 * @param endpoint endpoint
 * @param p256dh clé publique du navigateur
 * @param auth secret d'authentification
 */
public record PushTarget(long id, String endpoint, String p256dh, String auth) {

  @Override
  public String toString() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

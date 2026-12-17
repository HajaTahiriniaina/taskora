package com.taskora.notification.application.port.out;

/** Lecture de la configuration Web Push, sans aucune valeur privée (N-ADR-12 point 1). */
public interface VapidConfigPort {

  /**
   * Les deux clés VAPID sont configurées.
   *
   * @return vrai si le Web Push est configuré
   */
  boolean configured();

  /**
   * Chaîne publique configurée, octet pour octet.
   *
   * @return clé publique, ou chaîne vide
   */
  String publicKey();
}

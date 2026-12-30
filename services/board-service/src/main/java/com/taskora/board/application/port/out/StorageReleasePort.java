package com.taskora.board.application.port.out;

/**
 * Livraison d'un message {@code StorageKeysReleased} à attachment-service (effects.internal.yaml).
 */
public interface StorageReleasePort {

  /**
   * Envoie la charge telle quelle à {@code POST /internal/storage/release} avec {@code
   * INTERNAL_SECRET_BOARD_TO_ATTACHMENT} : 200 conforme → livré ; 400, 401 → échec définitif ; 404,
   * 5xx, délai, 200 non conforme → rejouable.
   *
   * @param payloadJson charge {@code StorageKeysReleased}
   * @return issue
   */
  DeliveryOutcome release(String payloadJson);
}

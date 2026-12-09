package com.taskora.board.adapter.out.symfony;

import com.taskora.board.application.port.out.DeliveryOutcome;
import com.taskora.board.application.port.out.StorageReleasePort;
import java.time.Duration;

/**
 * Client de {@code POST /internal/storage/release} (Symfony, {@code
 * symfony.internal.yaml#releaseStorageKeys}, B-ADR-17 point 7), secret {@code
 * INTERNAL_SECRET_BOARD_TO_SYMFONY} en {@code X-Internal-Secret}, connexion 1 s, réponse 20 s
 * (squelette).
 */
public class SymfonyStorageReleaseClient implements StorageReleasePort {
  private final String baseUrl;
  private final String secret;
  private final Duration connectTimeout;
  private final Duration readTimeout;

  /**
   * Crée le client avec les délais de B-ADR-17 (connexion 1 s, réponse 20 s).
   *
   * @param baseUrl URL interne de Symfony
   * @param secret secret de board-service pour Symfony
   */
  public SymfonyStorageReleaseClient(String baseUrl, String secret) {
    this(baseUrl, secret, Duration.ofSeconds(1), Duration.ofSeconds(20));
  }

  /**
   * Crée le client.
   *
   * @param baseUrl URL interne de Symfony
   * @param secret secret de board-service pour Symfony
   * @param connectTimeout délai de connexion
   * @param readTimeout délai de réponse
   */
  public SymfonyStorageReleaseClient(
      String baseUrl, String secret, Duration connectTimeout, Duration readTimeout) {
    this.baseUrl = baseUrl;
    this.secret = secret;
    this.connectTimeout = connectTimeout;
    this.readTimeout = readTimeout;
  }

  @Override
  public DeliveryOutcome release(String payloadJson) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

package com.taskora.board.adapter.out.symfony;

import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.domain.model.StoredObject;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Client de {@code POST /internal/storage/inspect} (Symfony, {@code
 * symfony.internal.yaml#inspectStorageObjects}, B-ADR-16), secret {@code
 * INTERNAL_SECRET_BOARD_TO_SYMFONY} en {@code X-Internal-Secret}, connexion 1 s, réponse 3 s,
 * validation stricte du corps ; tout échec → {@code StorageInspectionFailedException}. Journal sans
 * clé ni nom de fichier.
 */
public class SymfonyStorageInspectionClient implements StorageInspectionPort {

  /**
   * Crée le client avec les délais de B-ADR-16 (connexion 1 s, réponse 3 s).
   *
   * @param baseUrl URL interne de Symfony
   * @param secret secret de board-service pour Symfony
   */
  public SymfonyStorageInspectionClient(String baseUrl, String secret) {
    this(baseUrl, secret, Duration.ofSeconds(1), Duration.ofSeconds(3));
  }

  /**
   * Crée le client.
   *
   * @param baseUrl URL interne de Symfony
   * @param secret secret de board-service pour Symfony
   * @param connectTimeout délai de connexion
   * @param readTimeout délai de réponse
   */
  @SuppressWarnings("unused")
  public SymfonyStorageInspectionClient(
      String baseUrl, String secret, Duration connectTimeout, Duration readTimeout) {
    // Squelette (BackTesteur) : implémentation par BackCodeur.
  }

  @Override
  public Map<String, Optional<StoredObject>> inspect(List<String> keys) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

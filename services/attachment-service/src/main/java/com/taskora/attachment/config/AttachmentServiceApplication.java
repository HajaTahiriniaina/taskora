package com.taskora.attachment.config;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Point d'entrée d'attachment-service (phase 4, A-ATT-1 à A-ATT-10).
 *
 * <p>Contrat avec les tests (étape 1 de T0) :
 *
 * <ul>
 *   <li>la configuration est lue par les <b>noms</b> d'A-ATT-7 dans l'{@code Environment} ; les
 *       tests d'intégration les fournissent comme propriétés ({@code @DynamicPropertySource}) ou
 *       comme variables d'environnement d'un processus enfant ;
 *   <li>{@link ConfigurationGuard} refuse le démarrage avant toute connexion (code de sortie non
 *       nul, message exact sans valeur) ;
 *   <li>avec {@code --attachment.storage-check}, {@code main} exécute le contrôle du stockage dans
 *       un contexte sans serveur web, sans {@code DataSource} ni Flyway, écrit ses lignes sur la
 *       sortie standard et termine le processus avec le code 0 ou 1 ;
 *   <li>API sur {@code server.port} (8080), gestion sur {@code management.server.port} (8091),
 *       {@code /actuator/health} seulement.
 * </ul>
 */
@SpringBootApplication
public class AttachmentServiceApplication {

  /**
   * Démarre le service, ou la commande {@code --attachment.storage-check}.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

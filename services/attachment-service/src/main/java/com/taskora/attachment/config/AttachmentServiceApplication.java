package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.cli.StorageCheckRunner;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.service.StorageCheckService;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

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
// Pas d'utilisateur en mémoire ni de mot de passe généré : aucune route authentifiée en T0.
@SpringBootApplication(
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class AttachmentServiceApplication {

  /**
   * Démarre le service, ou la commande {@code --attachment.storage-check}.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    if (StorageCheckRunner.requested(args)) {
      System.exit(storageCheck(args));
    }
    try {
      SpringApplication.run(AttachmentServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }

  /**
   * Contrôle du stockage dans un contexte minimal.
   *
   * @param args arguments
   * @return code de sortie (0 ou 1)
   */
  static int storageCheck(String... args) {
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(StorageCheckContext.class)
            .web(WebApplicationType.NONE)
            .logStartupInfo(false)
            .run(args)) {
      StorageCheckService service =
          new StorageCheckService(
              context.getBean(ObjectStoragePort.class), context.getBean(RandomHexPort.class));
      return new StorageCheckRunner(service, System.out)
          .run(Path.of(System.getProperty("java.io.tmpdir")));
    } catch (RuntimeException e) {
      // Configuration refusée : déjà rapportée par Spring Boot, sans valeur.
      return 1;
    }
  }
}

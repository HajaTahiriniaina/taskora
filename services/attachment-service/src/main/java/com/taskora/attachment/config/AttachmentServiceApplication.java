package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.cli.StorageCheckRunner;
import com.taskora.attachment.adapter.in.cli.StorageListRunner;
import com.taskora.attachment.adapter.in.cli.VerifyCommandRunner;
import com.taskora.attachment.application.port.in.VerifyAttachmentInvariantsUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.service.ListStoredFilesService;
import com.taskora.attachment.application.service.StorageCheckService;
import java.io.PrintStream;
import java.nio.file.Path;
import java.security.Security;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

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
 *       sortie standard et termine le processus avec le code 0 ou 1 ; {@code
 *       --attachment.storage-list} (SC-ATTACH-070) fait de même, journaux sur l'erreur standard ;
 *   <li>API sur {@code server.port} (8080), gestion sur {@code management.server.port} (8091),
 *       {@code /actuator/health} seulement.
 * </ul>
 */
// Pas d'utilisateur en mémoire ni de mot de passe généré : aucune route authentifiée en T0.
@SpringBootApplication(
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
@ComponentScan(
    excludeFilters = {
      @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
      @ComponentScan.Filter(
          type = FilterType.CUSTOM,
          classes = AutoConfigurationExcludeFilter.class),
      @ComponentScan.Filter(
          type = FilterType.ASSIGNABLE_TYPE,
          classes = {VerifyContext.class, StorageCheckContext.class})
    })
public class AttachmentServiceApplication {

  /**
   * Démarre le service, ou une commande ({@code --attachment.storage-check}, {@code
   * --attachment.storage-list}, {@code --attachment.verify}).
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    // D-DNS : un convertisseur arrêté ou recréé doit être rejoint vite (SC-ATTACH-055) ; la JVM
    // garderait sinon l'échec de résolution 10 s et l'ancienne adresse 30 s. Lu à la première
    // résolution seulement ; java.security fixe déjà l'échec, qu'un -D ne remplacerait pas.
    Security.setProperty("networkaddress.cache.negative.ttl", "0");
    Security.setProperty("networkaddress.cache.ttl", "5");
    if (StorageCheckRunner.requested(args)) {
      System.exit(storageCheck(args));
    }
    if (StorageListRunner.requested(args)) {
      System.exit(storageList(args));
    }
    if (VerifyCommandRunner.requested(args)) {
      System.exit(verify(args));
    }
    try {
      SpringApplication.run(AttachmentServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }

  /**
   * Compteurs d'invariants ({@code --attachment.verify}) dans un contexte minimal : base en lecture
   * seule, sans serveur web, sans client S3, sans migration (A-ATT-15).
   *
   * @param args arguments
   * @return code de sortie (0, 1 ou 2)
   */
  static int verify(String... args) {
    VerifyCommandRunner.Request request = VerifyCommandRunner.parse(args);
    if (request == null) {
      IO.println("attachment.verify : mode ou fichier d'état invalide");
      return 1;
    }
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(VerifyContext.class)
            .web(WebApplicationType.NONE)
            .logStartupInfo(false)
            // Flyway journalise l'adresse JDBC : la sortie de la commande n'en porte aucune.
            .properties("logging.level.org.flywaydb=WARN", "logging.level.com.zaxxer.hikari=WARN")
            .run(args)) {
      context.getBean("schemaValidation", Runnable.class).run();
      return new VerifyCommandRunner(
              context.getBean(VerifyAttachmentInvariantsUseCase.class), System.out)
          .run(request);
    } catch (RuntimeException e) {
      // Configuration, base ou schéma refusés : erreur technique, sans valeur dans la sortie.
      IO.println("attachment.verify : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  /**
   * Liste des fichiers du stockage, dans le même contexte minimal que le contrôle. La sortie
   * standard est lue par board-service : tout ce que Spring y écrirait part sur l'erreur standard.
   *
   * @param args arguments
   * @return code de sortie (0 ou 1)
   */
  static int storageList(String... args) {
    PrintStream list = System.out;
    System.setOut(System.err);
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(StorageCheckContext.class)
            .web(WebApplicationType.NONE)
            .logStartupInfo(false)
            .run(args)) {
      ListStoredFilesService service =
          new ListStoredFilesService(context.getBean(ObjectStoragePort.class), Clock.systemUTC());
      return new StorageListRunner(service, list, System.err).run();
    } catch (RuntimeException e) {
      // Configuration refusée : déjà rapportée par Spring Boot, sans valeur.
      return 1;
    } finally {
      System.setOut(list);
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

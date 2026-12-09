package com.taskora.attachment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.storage.S3StorageSettings;
import com.taskora.attachment.application.port.out.TransactionalWork;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.config.AttachmentProperties;
import com.taskora.attachment.support.Sentinels;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-032 (critique) — les cinq règles hexagonales (backend-hexagonal.md §3, règle 4 adaptée
 * par B-ADR-1) et celles d'A-ATT-1 points 4 et 5. SC-ATTACH-028 : aucun {@code toString()} d'objet
 * de configuration dans les journaux, et ce {@code toString()} ne contient aucune valeur.
 *
 * <p>Vert attendu dès T0 pour les règles statiques (les squelettes les respectent ; les règles
 * transactionnelles portent {@code allowEmptyShould(true)}, aucun code transactionnel en T0). Rouge
 * en T0 : {@link #configurationToStringWithoutValues()} ({@code toString()} non écrit).
 */
class ArchitectureTest {
  private static final String ROOT = "com.taskora.attachment";
  private static final String[] NULLNESS = {"org.checkerframework..", "org.jspecify.."};

  static final ArchRule domainIsPure =
      classes()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage(ROOT + ".domain..", "java..", NULLNESS[0], NULLNESS[1])
          .as("SC-ATTACH-032 — règle 1 : domain ne dépend que de domain et du JDK");

  static final ArchRule domainWithoutFrameworks =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.springframework..",
              "jakarta..",
              "com.fasterxml..",
              "tools.jackson..",
              "java.sql..",
              "javax.sql..",
              "software.amazon.awssdk..",
              "org.apache.tika..",
              "com.ibm.icu..")
          .as(
              "SC-ATTACH-032 — A-ATT-1 point 5 : domain sans Spring, JDBC, AWS SDK, Jackson, Tika"
                  + " ni ICU");

  static final ArchRule applicationDependsOnDomainOnly =
      classes()
          .that()
          .resideInAPackage(ROOT + ".application..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".application..", ROOT + ".domain..", "java..", NULLNESS[0], NULLNESS[1])
          .as("SC-ATTACH-032 — règle 2 : application ne dépend que de domain et du JDK");

  static final ArchRule coreIgnoresAdapters =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".adapter..", ROOT + ".config..")
          .as("SC-ATTACH-032 — règle 3 : domain et application ignorent adapters et config");

  static final ArchRule adaptersIndependent =
      slices()
          .matching(ROOT + ".adapter.(*).(*)..")
          .should()
          .notDependOnEachOther()
          .as("SC-ATTACH-032 — règle 3 : aucun adapter n'en appelle un autre directement");

  static final ArchRule jdbcConfined =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.persistence..", ROOT + ".config..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..")
          .as("SC-ATTACH-032 — règle 4 (B-ADR-1) : JDBC seulement dans adapter.out.persistence");

  static final ArchRule noJpa =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("jakarta.persistence..", "org.hibernate..")
          .as("SC-ATTACH-032 — A-ATT-1 point 2 : ni JPA ni Hibernate");

  static final ArchRule noDataRest =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.springframework.data.rest..")
          .orShould()
          .beAnnotatedWith("org.springframework.data.rest.core.annotation.RepositoryRestResource")
          .as("SC-ATTACH-032 — A-ATT-1 point 5 : aucune RepositoryRestResource");

  static final ArchRule noCycles =
      slices()
          .matching(ROOT + ".(*)..")
          .should()
          .beFreeOfCycles()
          .as("SC-ATTACH-032 — règle 5 : aucun cycle");

  static final ArchRule noAdapterCycles =
      slices()
          .matching(ROOT + ".adapter.(**)")
          .should()
          .beFreeOfCycles()
          .as("SC-ATTACH-032 — règle 5 : aucun cycle entre sous-paquets d'adapter");

  static final ArchRule awsConfined =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.storage..", ROOT + ".config..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("software.amazon.awssdk..")
          .as("SC-ATTACH-032 — AWS SDK confiné à adapter.out.storage et config");

  static final ArchRule tikaConfined =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.detection..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.apache.tika..")
          .as("SC-ATTACH-032 — Tika confiné à adapter.out.detection");

  static final ArchRule icuConfined =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.text..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("com.ibm.icu..")
          .as("SC-ATTACH-032 — ICU4J confiné à adapter.out.text");

  static final ArchRule securityDecidesOnRoutedPath =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + "..security..", ROOT + ".config..")
          .should()
          .callMethod(HttpServletRequest.class, "getRequestURI")
          .orShould()
          .callMethod(HttpServletRequest.class, "getServletPath")
          .orShould()
          .callMethod(HttpServletRequest.class, "getPathInfo")
          .allowEmptyShould(true)
          .as(
              "SC-ATTACH-032 — B-ADR-5 point 5 : ni getRequestURI(), ni getServletPath(), ni"
                  + " getPathInfo() dans la sécurité");

  static final ArchRule inTransactionOnlyFromTx =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".application.tx..")
          .should()
          .callMethod(UnitOfWorkPort.class, "inTransaction", TransactionalWork.class)
          .allowEmptyShould(true)
          .as(
              "SC-ATTACH-032 — A-ATT-1 point 4 : inTransaction appelé seulement depuis application.tx");

  static final ArchRule txWithoutNetwork =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".application.tx..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter.out.storage..",
              ROOT + ".adapter.out.gotenberg..",
              "java.net.http..",
              "org.springframework.web.client..",
              "software.amazon.awssdk..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".application.port.out.ObjectStoragePort")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".application.port.out.ContentTypeDetectorPort")
          .allowEmptyShould(true)
          .as(
              "SC-ATTACH-032 — A-ATT-1 point 4 : aucun port ni adaptateur réseau dans"
                  + " application.tx (aucun appel réseau dans une transaction)");

  static final ArchRule configurationNeverStringified =
      noClasses()
          .should()
          .callMethod(AttachmentProperties.class, "toString")
          .orShould()
          .callMethod(S3StorageSettings.class, "toString")
          .as(
              "SC-ATTACH-028 — aucun toString() d'objet de configuration (AttachmentProperties,"
                  + " S3StorageSettings) appelé, donc jamais journalisé");

  private static final JavaClasses MAIN =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
          .importPackages(ROOT);

  static Stream<Arguments> rules() {
    return Stream.of(
            domainIsPure,
            domainWithoutFrameworks,
            applicationDependsOnDomainOnly,
            coreIgnoresAdapters,
            adaptersIndependent,
            jdbcConfined,
            noJpa,
            noDataRest,
            noCycles,
            noAdapterCycles,
            awsConfined,
            tikaConfined,
            icuConfined,
            securityDecidesOnRoutedPath,
            inTransactionOnlyFromTx,
            txWithoutNetwork,
            configurationNeverStringified)
        .map(r -> Arguments.of(r.getDescription(), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rules")
  @DisplayName("SC-ATTACH-032 — règles ArchUnit sur le code principal")
  void rule(String description, ArchRule rule) {
    assertThat(MAIN.containPackage(ROOT + ".domain.model")).isTrue();
    rule.check(MAIN);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — toString() d'AttachmentProperties et de S3StorageSettings sans aucune"
          + " valeur (sentinelles absentes)")
  void configurationToStringWithoutValues() {
    AttachmentProperties p =
        new AttachmentProperties(
            "jdbc:mariadb://" + Sentinels.BUCKET + ":3306/taskora",
            "attachment",
            Sentinels.DB_PASSWORD,
            ZoneId.of("Europe/Paris"),
            AttachmentProperties.StorageDriver.S3,
            Sentinels.BUCKET,
            "eu-west-3",
            Sentinels.AWS_KEY_ID,
            Sentinels.AWS_SECRET,
            URI.create("http://" + Sentinels.TOKEN + ".exemple.test"),
            "pref/",
            null,
            Path.of("/srv/uploads"),
            URI.create("http://converter:3000"),
            Sentinels.INTERNAL_SECRET,
            Path.of("/run/taskora/jwt/public.pem"),
            false,
            4);
    S3StorageSettings s =
        new S3StorageSettings(
            Sentinels.BUCKET,
            "eu-west-3",
            Sentinels.AWS_KEY_ID,
            Sentinels.AWS_SECRET,
            "http://" + Sentinels.TOKEN + ".exemple.test",
            "pref",
            null,
            Duration.ofSeconds(5),
            Duration.ofSeconds(60),
            Duration.ofSeconds(300));
    for (String text : new String[] {p.toString(), s.toString()}) {
      assertThat(text).isNotBlank();
      for (String secret : Sentinels.secrets()) {
        assertThat(text).doesNotContain(secret);
      }
      assertThat(text).doesNotContain(Sentinels.BUCKET);
    }
  }

  @ParameterizedTest(name = "{0} absent du classpath")
  @ValueSource(
      strings = {
        "jakarta.persistence.Entity",
        "org.hibernate.Session",
        "org.springframework.data.rest.core.config.RepositoryRestConfiguration",
        "org.springframework.data.jpa.repository.JpaRepository",
        "software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient",
        "org.testcontainers.containers.localstack.LocalStackContainer"
      })
  @DisplayName("SC-ATTACH-032 — JPA, Spring Data REST, Netty du SDK AWS et LocalStack absents")
  void forbiddenLibrariesAbsent(String className) {
    assertThatThrownBy(() -> Class.forName(className)).isInstanceOf(ClassNotFoundException.class);
  }
}

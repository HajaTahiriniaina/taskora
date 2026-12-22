package com.taskora.notification.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/**
 * SC-NOTIF-018 (critique) — règles d'architecture ajoutées par T1 (N-ADR-1, N-ADR-11) ; les règles
 * de T0 restent dans {@link ArchitectureTest}, inchangé. Rouge tant que les adaptateurs de T1 (sauf
 * squelettes) n'appellent pas ce que les règles exigent.
 */
class ArchitectureT1Test {
  private static final String ROOT = "com.taskora.notification";
  private static final String WEB = ROOT + ".adapter.in.web";
  private static final String PERSISTENCE = ROOT + ".adapter.out.persistence";
  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .importPackages(ROOT);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 les contrôleurs ne dépendent que des cas d'utilisation (application.port.in) :"
          + " ni services, ni ports de sortie, ni adaptateurs de sortie")
  void controllersDependOnlyOnUseCases() {
    List<JavaClass> controllers =
        classes.stream()
            .filter(
                c -> c.getPackageName().startsWith(WEB) && c.getSimpleName().endsWith("Controller"))
            .toList();
    assertThat(controllers).as("contrôleurs de T1").isNotEmpty();
    noClasses()
        .that()
        .haveSimpleNameEndingWith("Controller")
        .and()
        .resideInAPackage(WEB + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            ROOT + ".application.service..",
            ROOT + ".application.port.out..",
            ROOT + ".adapter.out..")
        .as("contrôleurs : cas d'utilisation seulement")
        .allowEmptyShould(false)
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 aucun JDBC hors adapter.out.persistence et config (adapter.in.web et adapter.in.cli compris)")
  void jdbcOnlyInPersistence() {
    noClasses()
        .that()
        .resideInAnyPackage(
            WEB + "..", ROOT + ".adapter.in.cli..", ROOT + ".application..", ROOT + ".domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("java.sql..", "javax.sql..", "org.springframework.jdbc..")
        .allowEmptyShould(false)
        .as("aucun JDBC hors adapter.out.persistence")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 les interfaces *Port résident dans application.port.out, les cas d'utilisation"
          + " (*UseCase, *Query) dans application.port.in")
  void portsAndUseCasesPlacement() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Port")
        .and()
        .areInterfaces()
        .should()
        .resideInAPackage(ROOT + ".application.port.out..")
        .as("*Port dans application.port.out")
        .check(classes);
    classes()
        .that()
        .haveSimpleNameEndingWith("UseCase")
        .should()
        .resideInAPackage(ROOT + ".application.port.in..")
        .andShould()
        .beInterfaces()
        .as("*UseCase dans application.port.in")
        .check(classes);
    classes()
        .that()
        .resideInAPackage(ROOT + ".application.port.in..")
        .and()
        .haveSimpleNameEndingWith("Query")
        .should()
        .beInterfaces()
        .allowEmptyShould(false)
        .as("*Query de application.port.in : interfaces")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 les classes de T1 annoncées par N-ADR-1 et N-ADR-11 existent dans les paquets prévus")
  void declaredClassesExist() {
    for (String name :
        List.of(
            ".application.port.in.ListNotificationsQuery",
            ".application.port.in.CountUnreadQuery",
            ".application.port.in.MarkReadUseCase",
            ".application.port.in.MarkAllReadUseCase",
            ".application.port.in.DeleteNotificationUseCase",
            ".application.port.in.VerifyNotificationInvariantsUseCase",
            ".application.port.out.NotificationQueryPort",
            ".application.port.out.NotificationCommandPort",
            ".application.port.out.InvariantQueryPort",
            ".adapter.in.web.PathIdConverter",
            ".adapter.in.web.ApiErrorHandler",
            ".adapter.in.web.security.LexikCompatibleJwtFilter",
            ".adapter.in.web.security.LexikAuthenticationEntryPoint",
            ".adapter.in.web.security.LexikTokenExtractor",
            ".adapter.in.cli.VerifyCommandRunner",
            ".adapter.out.security.NimbusTokenVerifier")) {
      assertThat(classes.contain(ROOT + name)).as(name).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 les ports de lecture, d'écriture et d'invariants ont un adaptateur Jdbc* dans"
          + " adapter.out.persistence")
  void portsImplementedByJdbcAdapters() {
    for (String port :
        List.of("NotificationQueryPort", "NotificationCommandPort", "InvariantQueryPort")) {
      classes()
          .that()
          .implement(ROOT + ".application.port.out." + port)
          .should()
          .resideInAPackage(PERSISTENCE)
          .andShould()
          .haveSimpleNameStartingWith("Jdbc")
          .allowEmptyShould(false)
          .as(port + " implémenté par un Jdbc* de adapter.out.persistence")
          .check(classes);
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 le chargement PEM de la clé publique JWT (KeyFactory, X509EncodedKeySpec) est dans"
          + " ..config.. : au moins une classe de config l'appelle, aucune autre hors adapter.out.push")
  void publicKeyLoadingLivesInConfig() {
    DescribedPredicate<JavaCall<?>> keyFactoryUse =
        DescribedPredicate.describe(
            "appel de KeyFactory",
            call -> call.getTargetOwner().isEquivalentTo(java.security.KeyFactory.class));
    assertThat(
            classes.stream()
                .filter(c -> c.getPackageName().startsWith(ROOT + ".config"))
                .anyMatch(c -> c.getMethodCallsFromSelf().stream().anyMatch(keyFactoryUse)))
        .as("une classe de ..config.. charge la clé publique (KeyFactory)")
        .isTrue();
    noClasses()
        .that()
        .resideOutsideOfPackages(ROOT + ".config..", ROOT + ".adapter.out.push..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName("java.security.KeyFactory")
        .orShould()
        .dependOnClassesThat()
        .resideInAPackage("java.security.spec..")
        .as("KeyFactory et java.security.spec hors config et adapter.out.push")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 aucun appel Logger.x(String, Throwable) : une trace de pile peut citer message,"
          + " jeton ou adresse (R-N9)")
  void noLoggerWithThrowable() {
    DescribedPredicate<JavaCall<?>> logWithThrowable =
        DescribedPredicate.describe(
            "Logger.<niveau>(String, Throwable)",
            call -> {
              if (!call.getTargetOwner().isEquivalentTo(Logger.class)) {
                return false;
              }
              var params = call.getTarget().getRawParameterTypes();
              return params.size() == 2
                  && params.get(1).isEquivalentTo(Throwable.class)
                  && List.of("trace", "debug", "info", "warn", "error")
                      .contains(call.getTarget().getName());
            });
    noClasses()
        .should()
        .callMethodWhere(logWithThrowable)
        .as("pas de Logger.x(String, Throwable)")
        .check(classes);
  }
}

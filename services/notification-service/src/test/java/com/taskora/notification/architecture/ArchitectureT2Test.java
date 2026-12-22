package com.taskora.notification.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-NOTIF-018 (critique, volet T2) — règles de N-ADR-12 point 1 ; {@code ArchitectureTest} et
 * {@code ArchitectureT1Test} restent inchangés. Les squelettes existent : les assertions de câblage
 * (contrôleur exposé, transaction, port utilisé, mode appelé) sont rouges avant le code.
 */
class ArchitectureT2Test {
  private static final String ROOT = "com.taskora.notification";
  private static final String PORT = ROOT + ".application.port.out.PushSubscriptionPort";
  private static final String CONTROLLER = ROOT + ".adapter.in.web.PushController";
  private static final String FINGERPRINT = ROOT + ".adapter.in.cli.VapidFingerprintCommandRunner";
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
  @DisplayName("SC-NOTIF-018 les classes de N-ADR-12 point 1 existent dans les paquets prévus")
  void declaredClassesExist() {
    for (String name :
        List.of(
            ROOT + ".application.port.in.GetPushConfigQuery",
            ROOT + ".application.port.in.SubscribeUseCase",
            ROOT + ".application.port.in.UnsubscribeUseCase",
            ROOT + ".application.port.in.RemoveDeviceUseCase",
            ROOT + ".application.port.in.SendTestPushUseCase",
            PORT,
            ROOT + ".adapter.out.persistence.JdbcPushSubscriptions",
            CONTROLLER,
            FINGERPRINT)) {
      assertThat(classes.contain(name)).as(name).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 PushSubscriptionPort est implémenté par un Jdbc* de adapter.out.persistence")
  void portImplementedByJdbcAdapter() {
    classes()
        .that()
        .implement(PORT)
        .should()
        .resideInAPackage(ROOT + ".adapter.out.persistence")
        .andShould()
        .haveSimpleNameStartingWith("Jdbc")
        .allowEmptyShould(false)
        .check(classes);
  }

  @Test
  @DisplayName("SC-NOTIF-018 PushController est un @RestController qui ne dépend que de port.in")
  void controllerDependsOnUseCasesOnly() {
    classes()
        .that()
        .haveFullyQualifiedName(CONTROLLER)
        .should()
        .beAnnotatedWith("org.springframework.web.bind.annotation.RestController")
        .check(classes);
    noClasses()
        .that()
        .haveFullyQualifiedName(CONTROLLER)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            ROOT + ".application.service..",
            ROOT + ".application.tx..",
            ROOT + ".application.port.out..",
            ROOT + ".adapter.out..")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 application.service et application.tx sans adapter.out.push, org.apache.hc ni"
          + " java.net ; PushSubscriptionPort utilisé par l'application")
  void applicationWithoutNetwork() {
    noClasses()
        .that()
        .resideInAnyPackage(ROOT + ".application.service..", ROOT + ".application.tx..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(ROOT + ".adapter.out.push..", "org.apache.hc..", "java.net..")
        .allowEmptyShould(false)
        .check(classes);
    assertThat(
            classes.stream()
                .filter(c -> c.getPackageName().startsWith(ROOT + ".application."))
                .filter(c -> !c.getPackageName().startsWith(ROOT + ".application.port."))
                .anyMatch(c -> dependsOn(c, PORT)))
        .as("un service ou un cas transactionnel utilise PushSubscriptionPort")
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 l'abonnement passe par UnitOfWorkPort depuis application.tx, et aucune classe de"
          + " application.tx ne dépend de PushGatewayPort")
  void transactionWithoutGateway() {
    assertThat(
            classes.stream()
                .filter(c -> c.getPackageName().startsWith(ROOT + ".application.tx"))
                .anyMatch(c ->
                    c.getMethodCallsFromSelf().stream()
                        .anyMatch(call ->
                            "inTransaction".equals(call.getTarget().getName())
                                && call.getTargetOwner()
                                    .getFullName()
                                    .equals(ROOT + ".application.port.out.UnitOfWorkPort"))))
        .as("une classe de application.tx appelle UnitOfWorkPort#inTransaction")
        .isTrue();
    noClasses()
        .that()
        .resideInAPackage(ROOT + ".application.tx..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(ROOT + ".application.port.out.PushGatewayPort")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 le mode d'empreinte est dans adapter.in.cli, appelé par le point d'entrée, sans"
          + " javax.sql ni JDBC")
  void fingerprintWithoutDatabase() {
    noClasses()
        .that()
        .haveNameMatching(FINGERPRINT.replace(".", "\\.") + "(\\$.*)?")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "javax.sql..",
            "java.sql..",
            "org.springframework.jdbc..",
            "com.zaxxer.hikari..",
            "org.flywaydb..",
            "org.mariadb..")
        .allowEmptyShould(false)
        .check(classes);
    assertThat(dependsOn(classes.get(ROOT + ".config.NotificationServiceApplication"), FINGERPRINT))
        .as("NotificationServiceApplication appelle le mode d'empreinte")
        .isTrue();
  }

  private static boolean dependsOn(JavaClass from, String target) {
    return from.getDirectDependenciesFromSelf().stream()
        .anyMatch(d -> d.getTargetClass().getFullName().equals(target));
  }
}

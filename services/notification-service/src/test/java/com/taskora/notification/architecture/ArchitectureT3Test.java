package com.taskora.notification.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-018, lot A (création interne). Les règles de T0 à T2 restent dans leurs classes. */
class ArchitectureT3Test {
  private static final String ROOT = "com.taskora.notification";
  private static final String CONTROLLER = ROOT + ".adapter.in.web.InternalNotificationController";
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
      "SC-NOTIF-018 T3 création : contrôleur, filtre de secret et adaptateurs Jdbc présents")
  void declaredClasses() {
    assertThat(classes.contain(CONTROLLER)).as(CONTROLLER).isTrue();
    assertThat(classes.contain(ROOT + ".adapter.in.web.security.InternalSecretFilter")).isTrue();
    for (String port :
        List.of(
            "EventReceiptPort",
            "NotificationCreationPort",
            "DirectoryPort",
            "PushDeliveryEnqueuePort")) {
      classes()
          .that()
          .implement(ROOT + ".application.port.out." + port)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence")
          .andShould()
          .haveSimpleNameStartingWith("Jdbc")
          .allowEmptyShould(false)
          .check(classes);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-018 le contrôleur interne ne dépend que de port.in et du domaine")
  void controllerUsesPortsOnly() {
    classes()
        .that()
        .haveFullyQualifiedName(CONTROLLER)
        .should()
        .beAnnotatedWith("org.springframework.web.bind.annotation.RestController")
        .allowEmptyShould(false)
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
        .allowEmptyShould(false)
        .check(classes);
  }
}

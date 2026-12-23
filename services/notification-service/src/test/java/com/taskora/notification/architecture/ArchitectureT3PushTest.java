package com.taskora.notification.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-018, lot B (envoi push). */
class ArchitectureT3PushTest {
  private static final String ROOT = "com.taskora.notification";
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
      "SC-NOTIF-018 T3 envoi : file, cibles, verrou dans Jdbc* ; relais et push-drain présents")
  void declaredClasses() {
    for (String port :
        List.of("PushDeliveryQueuePort", "PushTargetQueryPort", "SchedulerLockPort")) {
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
    assertThat(classes.stream().map(c -> c.getPackageName()))
        .contains(ROOT + ".adapter.in.scheduling");
    assertThat(classes.stream().map(c -> c.getName()))
        .anyMatch(n -> n.startsWith(ROOT + ".adapter.in.cli.PushDrain"));
    classes()
        .that()
        .implement(ROOT + ".application.port.out.PushWakeUpPort")
        .should()
        .resideOutsideOfPackage(ROOT + ".application..")
        .allowEmptyShould(false)
        .check(classes);
  }
}

package com.taskora.board.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.in.PurgeExpiredTrashUseCase;
import com.taskora.board.application.port.in.PurgeTrashUseCase;
import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.PurgeLockPort;
import com.taskora.board.application.port.out.StorageReleasePort;
import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * B-ADR-17 (T5) — placement des ajouts de T5 dans l'hexagone : chaque port est implémenté par
 * l'adapter prévu et nulle part ailleurs ; le cœur de la purge et les cas d'utilisation de T5 ne
 * dépendent d'aucun adapter, du cadriciel ni du système de fichiers ; le domaine de T5 est pur ; le
 * verrou nommé de MariaDB n'est nommé que dans {@code MariaDbNamedLock}.
 */
@AnalyzeClasses(
    packages = "com.taskora.board",
    importOptions = ImportOption.DoNotIncludeTests.class)
class T5ArchitectureTest {
  private static final String ROOT = "com.taskora.board";
  private static final Path MAIN = Path.of("src/main/java/com/taskora/board");

  @ArchTest
  static final ArchRule accessQueryInPersistence =
      classes()
          .that()
          .implement(TrashAccessQueryPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence..")
          .as("B-ADR-17 — TrashAccessQueryPort implémenté seulement dans adapter.out.persistence");

  @ArchTest
  static final ArchRule purgeCommandsInPersistence =
      classes()
          .that()
          .implement(TrashPurgeCommandPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence..")
          .as("B-ADR-17 — TrashPurgeCommandPort implémenté seulement dans adapter.out.persistence");

  @ArchTest
  static final ArchRule expiredQueryInPersistence =
      classes()
          .that()
          .implement(ExpiredTrashQueryPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence..")
          .as("B-ADR-17 — ExpiredTrashQueryPort implémenté seulement dans adapter.out.persistence");

  @ArchTest
  static final ArchRule locksInPersistence =
      classes()
          .that()
          .implement(PurgeLockPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence..")
          .as("B-ADR-17 — PurgeLockPort implémenté seulement dans adapter.out.persistence");

  @ArchTest
  static final ArchRule clockInPersistence =
      classes()
          .that()
          .implement(TrashClockPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.persistence..")
          .as(
              "B-ADR-17 — TrashClockPort (LegacyClock) implémenté seulement dans adapter.out.persistence");

  @ArchTest
  static final ArchRule switchInPurgeSwitchAdapter =
      classes()
          .that()
          .implement(TrashPurgeSwitchPort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.purgeswitch..")
          .as("B-ADR-17 — TrashPurgeSwitchPort implémenté seulement dans adapter.out.purgeswitch");

  @ArchTest
  static final ArchRule releaseInSymfonyAdapter =
      classes()
          .that()
          .implement(StorageReleasePort.class)
          .should()
          .resideInAPackage(ROOT + ".adapter.out.symfony..")
          .as("B-ADR-17 — StorageReleasePort implémenté seulement dans adapter.out.symfony");

  @ArchTest
  static final ArchRule purgeUseCasesImplementedInServices =
      classes()
          .that()
          .implement(PurgeTrashUseCase.class)
          .or()
          .implement(PurgeExpiredTrashUseCase.class)
          .should()
          .resideInAPackage(ROOT + ".application.service..")
          .as("B-ADR-17 — les cas d'utilisation de T5 sont implémentés dans application.service");

  @ArchTest
  static final ArchRule purgeServicesWithoutAdaptersOrFramework =
      noClasses()
          .that()
          .haveSimpleName("TrashPurger")
          .or()
          .haveSimpleName("PurgeTrashService")
          .or()
          .haveSimpleName("ExpiredTrashPurgeService")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter..",
              "org.springframework..",
              "java.sql..",
              "javax.sql..",
              "java.nio.file..",
              "java.net.http..")
          .as(
              "B-ADR-17 — cœur de la purge et services : ports seulement, ni Spring, ni JDBC, ni fichier");

  @ArchTest
  static final ArchRule applicationAndDomainWithoutFiles =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".application..", ROOT + ".domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("java.nio.file..")
          .as(
              "B-ADR-17 point 6 — la lecture de l'interrupteur est un adapter : aucun fichier dans application ni domain");

  @ArchTest
  static final ArchRule purgeDomainPure =
      noClasses()
          .that()
          .haveSimpleName("PurgeCadence")
          .or()
          .haveSimpleName("PurgeMode")
          .or()
          .haveSimpleName("PurgeTarget")
          .or()
          .haveSimpleName("StorageKeys")
          .or()
          .haveSimpleName("AttachmentFileKeys")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".application..",
              ROOT + ".adapter..",
              "org.springframework..",
              "java.sql..",
              "java.net.http..",
              "java.nio.file..")
          .as("B-ADR-17 — domaine de la purge (cadence, mode, clés) : Java pur");

  @ArchTest
  static final ArchRule purgeEventsInDomain =
      classes()
          .that()
          .haveSimpleName("CardPurged")
          .or()
          .haveSimpleName("ListPurged")
          .or()
          .haveSimpleName("BoardPurged")
          .or()
          .haveSimpleName("StorageKeysReleased")
          .or()
          .haveSimpleName("PurgeTrigger")
          .should()
          .resideInAPackage(ROOT + ".domain.event..")
          .as("B-ADR-17 — les événements de la purge sont des événements de domaine");

  @ArchTest
  static final ArchRule schedulerDependsOnUseCaseOnly =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".adapter.in.scheduling..")
          .and()
          .haveSimpleName("TrashPurgeScheduler")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter.out..", "java.sql..", "javax.sql..", "java.nio.file..")
          .as("B-ADR-17 — le planificateur ne passe que par les cas d'utilisation et ports");

  @Test
  @DisplayName(
      "SC-TRASH-012 — seule MariaDbNamedLock nomme la fonction de verrou de MariaDB (hors commentaires)")
  void namedLockFunctionOnlyInMariaDbNamedLock() throws IOException {
    assertThat(MAIN).as("sources de board-service").isDirectory();
    List<String> offenders;
    try (Stream<Path> files = Files.walk(MAIN)) {
      offenders =
          files
              .filter(p -> p.toString().endsWith(".java"))
              .filter(p -> !p.getFileName().toString().equals("MariaDbNamedLock.java"))
              .filter(T5ArchitectureTest::namesLockFunction)
              .map(p -> MAIN.relativize(p).toString())
              .toList();
    }
    assertThat(offenders).as("fichiers qui nomment GET_LOCK hors MariaDbNamedLock").isEmpty();
    Path lock = MAIN.resolve("adapter/out/persistence/MariaDbNamedLock.java");
    assertThat(lock).as("MariaDbNamedLock existe").isRegularFile();
    assertThat(namesLockFunction(lock)).as("MariaDbNamedLock nomme GET_LOCK").isTrue();
  }

  private static boolean namesLockFunction(Path file) {
    try {
      for (String line : Files.readAllLines(file)) {
        String t = line.strip();
        if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) {
          continue;
        }
        if (t.toUpperCase().contains("GET_LOCK") || t.toUpperCase().contains("RELEASE_LOCK")) {
          return true;
        }
      }
      return false;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}

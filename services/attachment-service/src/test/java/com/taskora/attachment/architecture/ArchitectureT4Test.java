package com.taskora.attachment.architecture;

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
 * SC-ATTACH-032 (volet T4) — contrôleurs vers les ports entrants seulement, ports sortants
 * implémentés par la persistance, ni stockage ni miniature dans une transaction (les corps de
 * transaction de toutes les classes sont aussi analysés par {@link ArchitectureT3Test}).
 */
class ArchitectureT4Test {
  private static final String ROOT = "com.taskora.attachment";
  private static final String PORT_IN = ROOT + ".application.port.in.";
  private static final String PORT_OUT = ROOT + ".application.port.out.";
  private static final String SERVICE = ROOT + ".application.service.";
  private static final String WEB = ROOT + ".adapter.in.web.";
  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 les trois cas d'utilisation de T4 sont des ports entrants implémentés")
  void useCases() {
    for (String name : List.of("InspectStorage", "ReleaseStorageKeys", "EnsureThumbnail")) {
      JavaClass port = classes.get(PORT_IN + name + "UseCase");
      assertThat(port.isInterface()).isTrue();
      assertThat(classes.get(SERVICE + name + "Service").isAssignableTo(port.getName())).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 les contrôleurs internes ne dépendent ni d'un port sortant, ni d'un service, ni d'un autre adaptateur, ni d'une transaction")
  void controllers() {
    noClasses()
        .that()
        .haveFullyQualifiedName(WEB + "InternalStorageController")
        .or()
        .haveFullyQualifiedName(WEB + "InternalThumbnailController")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            ROOT + ".application.port.out..",
            ROOT + ".application.service..",
            ROOT + ".application.tx..",
            ROOT + ".adapter.out..",
            "org.springframework.jdbc..")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 reçus, lecture et écriture de la miniature sont implémentés dans adapter.out.persistence")
  void persistencePorts() {
    for (String name :
        List.of(
            "StorageReleaseReceiptPort", "ThumbnailCandidateQueryPort", "ThumbnailKeyWritePort")) {
      assertThat(
              classes.stream()
                  .filter(c -> c.getPackageName().equals(ROOT + ".adapter.out.persistence"))
                  .anyMatch(c -> !c.isInterface() && c.isAssignableTo(PORT_OUT + name)))
          .as(name)
          .isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 le secret interne est contrôlé par un filtre de adapter.in.web.security")
  void secretFilter() {
    assertThat(classes.contain(WEB + "security.InternalSecretFilter")).isTrue();
  }

  @Test
  @DisplayName("SC-ATTACH-032 application.tx ignore le stockage, la miniature et l'ingestion")
  void transactionsWithoutStorageNorThumbnail() {
    noClasses()
        .that()
        .resideInAPackage(ROOT + ".application.tx..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PORT_OUT + "ObjectStoragePort")
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PORT_OUT + "ThumbnailGeneratorPort")
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName(SERVICE + "FileIngestion")
        .check(classes);
  }
}

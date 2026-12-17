package com.taskora.security.jwt;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * G-ADR-1 point 2 / G-ADR-2 : le module sert au réactif ET au servlet ; il ne dépend donc d'aucun
 * framework web ni de Spring, et ne connaît aucun service.
 */
class SecurityJwtArchitectureTest {
  private static JavaClasses classes;

  @BeforeAll
  static void importMainClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.taskora.security.jwt");
  }

  @Test
  @DisplayName("SC-GW-003 — le module expose l'API publique fixée par G-ADR-2")
  void publicApiExists() {
    assertThat(classes.stream().map(c -> c.getSimpleName()))
        .contains(
            "LexikTokenExtractor",
            "LexikJwtValidator",
            "JwtValidation",
            "LexikError",
            "LexikErrorResponse",
            "PublicKeyLoader");
  }

  @Test
  @DisplayName("SC-GW-003 — aucune dépendance org.springframework, jakarta.servlet ni reactor")
  void noSpringServletOrReactor() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..",
            "jakarta.servlet..",
            "javax.servlet..",
            "reactor..",
            "io.netty..")
        .check(classes);
  }

  @Test
  @DisplayName("SC-GW-003 — aucune dépendance vers un service Taskora")
  void noServiceDependency() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "com.taskora.identity..",
            "com.taskora.board..",
            "com.taskora.attachment..",
            "com.taskora.notification..",
            "com.taskora.gateway..")
        .check(classes);
  }
}

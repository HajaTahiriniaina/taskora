package com.taskora.gateway.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** G-ADR-3 — hexagone de la gateway ; les règles « security-jwt » sont dans le module lui-même. */
class GatewayArchitectureTest {
  private static JavaClasses classes;

  @BeforeAll
  static void importMainClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.taskora.gateway");
  }

  @Test
  @DisplayName("G-ADR-3 — le modèle de routage existe aux emplacements fixés")
  void routingModelExistsWhereTheAdrPutsIt() {
    for (String name :
        new String[] {
          "Family", "RouteTable", "ServiceAddresses", "PublicRoutes", "ForbiddenRoutes"
        }) {
      classes()
          .that()
          .haveSimpleName(name)
          .should()
          .resideInAPackage("com.taskora.gateway.domain.routing")
          .check(classes);
    }
    classes()
        .that()
        .haveSimpleName("ResolveUpstreamUseCase")
        .should()
        .resideInAPackage("com.taskora.gateway.application..")
        .check(classes);
    classes()
        .that()
        .haveSimpleName("UpstreamsFileState")
        .should()
        .resideInAPackage("com.taskora.gateway.application.port.out")
        .check(classes);
    classes()
        .that()
        .haveSimpleName("UpstreamsFileSource")
        .should()
        .resideInAPackage("com.taskora.gateway.adapter.out.upstreams")
        .check(classes);
    for (String name :
        new String[] {
          "StripIdentityHeadersFilter",
          "LexikJwtGatewayFilter",
          "InternalPathGuard",
          "UpstreamErrorHandler"
        }) {
      classes()
          .that()
          .haveSimpleName(name)
          .should()
          .resideInAPackage("com.taskora.gateway.adapter.in.web")
          .check(classes);
    }
  }

  @Test
  @DisplayName("G-ADR-3 — domain sans Spring, Reactor, Netty ni jakarta")
  void domainIsFramework() {
    noClasses()
        .that()
        .resideInAPackage("com.taskora.gateway.domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..",
            "reactor..",
            "io.netty..",
            "jakarta..",
            "com.taskora.gateway.adapter..",
            "com.taskora.gateway.application..")
        .check(classes);
  }

  @Test
  @DisplayName("G-ADR-3 — application ne dépend pas des adapters")
  void applicationDoesNotDependOnAdapters() {
    noClasses()
        .that()
        .resideInAPackage("com.taskora.gateway.application..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.taskora.gateway.adapter..")
        .check(classes);
  }

  @Test
  @DisplayName("G-ADR-3 — aucune dépendance vers identity, board, attachment ni notification")
  void noDependencyOnOtherServices() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "com.taskora.identity..",
            "com.taskora.board..",
            "com.taskora.attachment..",
            "com.taskora.notification..")
        .check(classes);
  }

  @Test
  @DisplayName(
      "G-ADR-3 / G-ADR-1 — aucune classe jakarta.servlet ni Spring Security, MVC ou accès aux données")
  void noServletNoSecurityNoData() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "jakarta.servlet..",
            "org.springframework.security..",
            "org.springframework.web.servlet..",
            "org.springframework.jdbc..",
            "org.springframework.data..")
        .check(classes);
  }

  @Test
  @DisplayName("G-ADR-3 — aucun cycle entre les tranches domain, application et adapter")
  void noCycles() {
    slices().matching("com.taskora.gateway.(*)..").should().beFreeOfCycles().check(classes);
  }
}

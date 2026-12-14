package com.taskora.attachment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/**
 * SC-ATTACH-032 (critique), SC-ATTACH-036, 028 — règles d'architecture ajoutées par T1
 * (backend-hexagonal.md §11 T1, A-ATT-13/14/15) ; les cinq règles de T0 restent dans {@link
 * ArchitectureTest}. Rouge tant que {@code UploadDeliveryController}, les ports d'invariants et les
 * adaptateurs JDBC n'existent pas.
 */
class ArchitectureT1Test {
  private static final String ROOT = "com.taskora.attachment";
  private static final String WEB = ROOT + ".adapter.in.web";
  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);
  }

  private static DescribedPredicate<JavaCall<?>> callTo(Class<?> owner, String method) {
    return DescribedPredicate.describe(
        "appel de " + owner.getSimpleName() + "." + method,
        call ->
            call.getTargetOwner().isEquivalentTo(owner)
                && call.getTarget().getName().equals(method));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — getRequestURI n'est appelé que dans adapter.in.web, et UploadDeliveryController"
          + " l'appelle (chemin brut non décodé, A-ATT-13 point 1)")
  void requestUriOnlyInWebAdapter() {
    noClasses()
        .that()
        .resideOutsideOfPackage(WEB + "..")
        .should()
        .callMethodWhere(callTo(HttpServletRequest.class, "getRequestURI"))
        .as("getRequestURI hors adapter.in.web")
        .check(classes);
    JavaClass controller = classes.get(WEB + ".UploadDeliveryController");
    assertThat(
            controller.getMethodCallsFromSelf().stream()
                .anyMatch(c -> callTo(HttpServletRequest.class, "getRequestURI").test(c)))
        .as("UploadDeliveryController appelle getRequestURI")
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — les contrôleurs ne dépendent que des cas d'utilisation (application.port.in),"
          + " ni des services, ni des ports de sortie, ni des adaptateurs de sortie")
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
      "SC-ATTACH-032 — les interfaces *Port résident dans application.port.out, les *UseCase dans application.port.in")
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
  }

  @Test
  @DisplayName(
      "SC-ATTACH-035 — A-ATT-13/15 : DownloadNameQueryPort, InvariantQueryPort, JdbcDownloadNameQuery et"
          + " JdbcInvariantQuery existent dans les packages prévus")
  void declaredClassesExist() {
    assertThat(classes.contain(ROOT + ".application.port.out.DownloadNameQueryPort")).isTrue();
    assertThat(classes.contain(ROOT + ".application.port.out.InvariantQueryPort")).isTrue();
    assertThat(classes.contain(ROOT + ".adapter.out.persistence.JdbcDownloadNameQuery")).isTrue();
    assertThat(classes.contain(ROOT + ".adapter.out.persistence.JdbcInvariantQuery")).isTrue();
    assertThat(classes.contain(ROOT + ".adapter.in.cli.VerifyCommandRunner")).isTrue();
    assertThat(classes.contain(ROOT + ".application.port.in.VerifyAttachmentInvariantsUseCase"))
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — aucun tampon complet ni flux de ressource dans adapter.in.web :"
          + " StreamingResponseBody, InputStreamResource et ByteArrayOutputStream sont interdits")
  void noBufferingInWeb() {
    noClasses()
        .that()
        .resideInAPackage(WEB + "..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(
            "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody")
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName("org.springframework.core.io.InputStreamResource")
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName("java.io.ByteArrayOutputStream")
        .as("adapter.in.web sans tampon complet")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — adapter.in.web n'appelle jamais request.getParameter (le drapeau download se lit"
          + " dans la requête brute, DownloadFlag)")
  void noGetParameter() {
    noClasses()
        .that()
        .resideInAPackage(WEB + "..")
        .should()
        .callMethodWhere(callTo(HttpServletRequest.class, "getParameter"))
        .as("pas de getParameter")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — aucun appel Logger.x(String, Throwable) : une trace de pile peut contenir clé,"
          + " nom ou URL (journal sans détail)")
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

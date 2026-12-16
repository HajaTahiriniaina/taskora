package com.taskora.attachment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-032 (volet T2, critique) — règles d'architecture ajoutées par T2 (backend-hexagonal.md
 * §11, A-ATT-19 à 21) : nouveaux ports dans {@code application.port.out}, cas d'utilisation dans
 * {@code application.port.in}, services et adaptateur d'image présents, adaptateurs sans dépendance
 * croisée, décodage d'image confiné à {@code adapter.out.image}, aucun appel au stockage ni à la
 * miniature dans une transaction (R-ATT7). Les cinq règles de T0 et celles de T1 restent dans
 * {@link ArchitectureTest} et {@link ArchitectureT1Test}.
 */
class ArchitectureT2Test {
  private static final String ROOT = "com.taskora.attachment";
  private static final String PORT_OUT = ROOT + ".application.port.out.";
  private static final String PORT_IN = ROOT + ".application.port.in.";
  private static final String SERVICE = ROOT + ".application.service.";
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
      "SC-ATTACH-032 — les 5 cas d'utilisation de T2 sont des interfaces de application.port.in et ont chacun un service"
          + " dans application.service")
  void useCasesAndServicesExist() {
    for (String useCase :
        List.of(
            "ListCardAttachments",
            "UploadCardAttachment",
            "RenameAttachment",
            "DeleteAttachment",
            "UploadRichTextFile")) {
      JavaClass port = classes.get(PORT_IN + useCase + "UseCase");
      assertThat(port.isInterface()).as(useCase).isTrue();
      assertThat(classes.contain(SERVICE + useCase + "Service")).as("service " + useCase).isTrue();
      assertThat(classes.get(SERVICE + useCase + "Service").isAssignableTo(port.getName()))
          .as("service implémente " + useCase)
          .isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — AttachmentWritePort, AttachmentListQueryPort, ActivityWriterPort, OutboxPort et"
          + " ThumbnailGeneratorPort sont des interfaces de application.port.out, chacune implémentée par un adaptateur")
  void newPortsHaveAdapters() {
    for (String port :
        List.of(
            "AttachmentWritePort",
            "AttachmentListQueryPort",
            "ActivityWriterPort",
            "OutboxPort",
            "ThumbnailGeneratorPort")) {
      JavaClass p = classes.get(PORT_OUT + port);
      assertThat(p.isInterface()).as(port).isTrue();
      assertThat(
              classes.stream()
                  .filter(c -> c.getPackageName().startsWith(ROOT + ".adapter.out"))
                  .anyMatch(c -> !c.isInterface() && c.isAssignableTo(p.getName())))
          .as("adaptateur de " + port)
          .isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — règles de domaine de T2 : ClientFilename, CorrectedRenameRule, ThumbnailRule, ExifOrientation et"
          + " AttachmentManagePolicy dans domain.model, sans dépendance vers Spring, JDBC, ImageIO ou AWT")
  void domainRulesArePure() {
    for (String rule :
        List.of(
            "ClientFilename",
            "CorrectedRenameRule",
            "ThumbnailRule",
            "ExifOrientation",
            "AttachmentManagePolicy")) {
      assertThat(classes.contain(ROOT + ".domain.model." + rule)).as(rule).isTrue();
    }
    noClasses()
        .that()
        .resideInAPackage(ROOT + ".domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..", "java.sql..", "javax.sql..", "javax.imageio..", "java.awt..")
        .allowEmptyShould(false)
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — le décodage d'image (ImageIO, AWT, bibliothèque WebP) est confiné à adapter.out.image, qui existe"
          + " et contient WebpThumbnailGenerator")
  void imageDecodingIsConfined() {
    assertThat(classes.contain(ROOT + ".adapter.out.image.WebpThumbnailGenerator")).isTrue();
    noClasses()
        .that()
        .resideOutsideOfPackage(ROOT + ".adapter.out.image..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("javax.imageio..", "java.awt..", "com.github.usefulness..")
        .as("décodage d'image hors adapter.out.image")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — adaptateurs de sortie (persistence, storage, image, detection, …) sans dépendance croisée ni cycle")
  void outboundAdaptersAreIndependent() {
    slices()
        .matching(ROOT + ".adapter.out.(*)..")
        .should()
        .notDependOnEachOther()
        .as("adaptateurs de sortie indépendants")
        .check(classes);
    slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — les contrôleurs de T2 (adapter.in.web) ne dépendent que des cas d'utilisation : ni service, ni port de"
          + " sortie, ni adaptateur de sortie")
  void controllersOfT2() {
    List<JavaClass> controllers =
        classes.stream()
            .filter(c ->
                c.getPackageName().equals(ROOT + ".adapter.in.web")
                    && c.getSimpleName().endsWith("Controller")
                    && (c.getSimpleName().contains("Upload")
                        || c.getSimpleName().contains("Rename")
                        || c.getSimpleName().contains("Delete")
                        || c.getSimpleName().contains("List")))
            .toList();
    assertThat(controllers).as("contrôleurs de T2").hasSizeGreaterThanOrEqualTo(2);
    for (JavaClass c : controllers) {
      assertThat(c.getDirectDependenciesFromSelf())
          .as(c.getSimpleName())
          .noneMatch(d ->
              d.getTargetClass().getPackageName().startsWith(ROOT + ".application.service")
                  || d.getTargetClass().getPackageName().startsWith(ROOT + ".application.port.out")
                  || d.getTargetClass().getPackageName().startsWith(ROOT + ".adapter.out"));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — les services de T2 ouvrent leurs transactions par UnitOfWorkPort.inTransaction (ajout, renommage,"
          + " suppression)")
  void servicesUseTheUnitOfWork() {
    for (String service : List.of("UploadCardAttachment", "RenameAttachment", "DeleteAttachment")) {
      assertThat(classes.contain(SERVICE + service + "Service")).as(service + " existe").isTrue();
      JavaClass c = classes.get(SERVICE + service + "Service");
      assertThat(
              c.getMethodCallsFromSelf().stream()
                  .anyMatch(call ->
                      call.getTargetOwner().isAssignableTo(PORT_OUT + "UnitOfWorkPort")
                          && call.getTarget().getName().equals("inTransaction")))
          .as(service + " : inTransaction")
          .isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — aucun appel à ObjectStoragePort, ThumbnailGeneratorPort ni ContentTypeDetectorPort depuis un"
          + " TransactionalWork (classe) ou depuis un corps de transaction (lambda qui écrit en base), appels directs et"
          + " indirects dans la classe")
  void noStorageCallInsideATransaction() {
    List<String> network =
        List.of(
            PORT_OUT + "ObjectStoragePort",
            PORT_OUT + "ThumbnailGeneratorPort",
            PORT_OUT + "ContentTypeDetectorPort");
    List<String> database =
        List.of(
            PORT_OUT + "AttachmentWritePort",
            PORT_OUT + "ActivityWriterPort",
            PORT_OUT + "OutboxPort");
    // classes qui implémentent TransactionalWork
    noClasses()
        .that()
        .implement(PORT_OUT + "TransactionalWork")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(network.get(0))
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName(network.get(1))
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName(network.get(2))
        .allowEmptyShould(true)
        .check(classes);
    // lambdas (corps de transaction) des services : qui écrit en base n'appelle pas le réseau
    methods()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage(ROOT + ".application.service..")
        .and()
        .haveNameStartingWith("lambda$")
        .should(
            new ArchCondition<JavaMethod>("ne pas mêler écriture en base et appel au stockage") {
              @Override
              public void check(JavaMethod method, ConditionEvents events) {
                Set<JavaCodeUnit> seen = new HashSet<>();
                boolean writes = reaches(method, database, seen, 0);
                boolean calls = reaches(method, network, new HashSet<>(), 0);
                if (writes && calls) {
                  events.add(
                      SimpleConditionEvent.violated(
                          method, method.getFullName() + " écrit en base et appelle le réseau"));
                }
              }
            })
        .allowEmptyShould(true)
        .check(classes);
    assertThat(
            classes.stream()
                .filter(c -> c.getName().startsWith(SERVICE))
                .flatMap(c -> c.getMethods().stream())
                .filter(m -> m.getName().startsWith("lambda$"))
                .anyMatch(m -> reaches(m, database, new HashSet<>(), 0)))
        .as("au moins un corps de transaction écrit en base")
        .isTrue();
  }

  private static boolean reaches(
      JavaCodeUnit unit, List<String> targets, Set<JavaCodeUnit> seen, int depth) {
    if (depth > 3 || !seen.add(unit)) {
      return false;
    }
    for (JavaAccess<?> access : unit.getAccessesFromSelf()) {
      if (targets.stream().anyMatch(t -> access.getTargetOwner().isAssignableTo(t))) {
        return true;
      }
    }
    for (var call : unit.getMethodCallsFromSelf()) {
      if (call.getTargetOwner().equals(unit.getOwner())) {
        for (JavaMethod next : call.getTarget().resolveMember().stream().toList()) {
          if (reaches(next, targets, seen, depth + 1)) {
            return true;
          }
        }
      }
    }
    return false;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — les interfaces *Port de T2 résident dans application.port.out et les *UseCase dans application.port.in")
  void placement() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Port")
        .and()
        .areInterfaces()
        .should()
        .resideInAPackage(ROOT + ".application.port.out..")
        .check(classes);
    classes()
        .that()
        .haveSimpleNameEndingWith("UseCase")
        .should()
        .resideInAPackage(ROOT + ".application.port.in..")
        .andShould()
        .beInterfaces()
        .check(classes);
  }
}

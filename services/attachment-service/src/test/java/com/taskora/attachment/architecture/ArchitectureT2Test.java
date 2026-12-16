package com.taskora.attachment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.application.port.out.TransactionalWork;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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

  private static final String TX = ROOT + ".application.tx";
  private static final Set<String> WRITE_SERVICES =
      Set.of(
          SERVICE + "UploadCardAttachmentService",
          SERVICE + "RenameAttachmentService",
          SERVICE + "DeleteAttachmentService");

  @Test
  @DisplayName(
      "SC-ATTACH-032 — les services de T2 ouvrent leurs transactions par application.tx.WriteTransactions (ajout,"
          + " renommage, suppression) ; personne d'autre n'appelle inTransaction et aucune autre voie de transaction"
          + " n'existe")
  void servicesUseTheUnitOfWork() {
    for (String service : WRITE_SERVICES) {
      assertThat(classes.contain(service)).as(service + " existe").isTrue();
      assertThat(
              classes.get(service).getCodeUnitAccessesFromSelf().stream()
                  .anyMatch(call ->
                      call.getTargetOwner().getName().equals(TX + ".WriteTransactions")
                          && "inTransaction".equals(call.getTarget().getName())))
          .as(service + " : WriteTransactions.inTransaction")
          .isTrue();
    }
    // La règle T0 ne voit que le type exact UnitOfWorkPort : ici, tout type assignable compte.
    List<String> violations = new ArrayList<>();
    for (JavaClass origin : classes) {
      for (var access : origin.getCodeUnitAccessesFromSelf()) {
        if (!"inTransaction".equals(access.getTarget().getName())
            || !access.getTargetOwner().isAssignableTo(PORT_OUT + "UnitOfWorkPort")) {
          continue;
        }
        boolean fromTx = TX.equals(origin.getPackageName());
        boolean serviceThroughTx =
            WRITE_SERVICES.contains(origin.getName())
                && access.getTargetOwner().getName().equals(TX + ".WriteTransactions");
        if (!fromTx && !serviceThroughTx) {
          violations.add(access.getDescription());
        }
      }
    }
    assertThat(violations).as("appels à inTransaction hors du circuit autorisé").isEmpty();
    assertThat(
            classes.stream()
                .filter(c -> c.isAssignableTo(PORT_OUT + "UnitOfWorkPort"))
                .map(JavaClass::getName)
                .collect(Collectors.toSet()))
        .as("aucune autre unité de travail")
        .containsExactlyInAnyOrder(
            PORT_OUT + "UnitOfWorkPort",
            TX + ".WriteTransactions",
            ROOT + ".adapter.out.persistence.JdbcUnitOfWork");
    noClasses()
        .that()
        .resideOutsideOfPackages(ROOT + ".adapter.out.persistence..", ROOT + ".config..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("org.springframework.transaction..", "jakarta.transaction..")
        .as("transactions confinées : ni @Transactional ni TransactionTemplate hors persistance")
        .check(classes);
    noClasses()
        .that()
        .resideInAPackage(TX + "..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PORT_OUT + "ThumbnailGeneratorPort")
        .orShould()
        .dependOnClassesThat()
        .resideInAnyPackage(ROOT + ".adapter.out.image..", ROOT + ".adapter.out.detection..")
        .as("aucun port ni adaptateur d'image ou de détection dans application.tx")
        .check(classes);
  }

  /*
   * ArchUnit rattache le code des lambdas à la méthode englobante, qui appelle aussi le stockage
   * hors transaction : la règle est donc vérifiée sur le bytecode (java.lang.classfile). Racines :
   * corps de chaque lambda ou référence de méthode convertie en TransactionalWork, run() de chaque
   * classe TransactionalWork, inTransaction de chaque UnitOfWorkPort. Fermeture : tous les appels
   * vers les classes analysées, implémentations comprises.
   */
  @Test
  @DisplayName(
      "SC-ATTACH-032 — aucun appel, direct ou indirect, à ObjectStoragePort, ThumbnailGeneratorPort ni"
          + " ContentTypeDetectorPort depuis un corps de transaction (lambda, référence de méthode, classe"
          + " TransactionalWork, unité de travail)")
  void noStorageCallInsideATransaction() {
    TransactionBodies bodies =
        new TransactionBodies(classes.stream().map(JavaClass::getName).toList());
    assertThat(bodies.creators())
        .as("chaque service d'écriture de T2 a un corps de transaction analysé")
        .containsAll(WRITE_SERVICES);
    for (String service : WRITE_SERVICES) {
      assertThat(bodies.reachableFrom(service))
          .as(service + " : le corps de transaction analysé écrit en base")
          .contains(PORT_OUT + "AttachmentWritePort");
    }
    assertThat(bodies.violations()).isEmpty();
  }

  static Stream<Arguments> counterExamples() {
    return Stream.of(
        Arguments.of(StorageInLambda.class, "ObjectStoragePort.deleteMany"),
        Arguments.of(ThumbnailThroughPrivateHelper.class, "ThumbnailGeneratorPort.generate"),
        Arguments.of(DetectionThroughMethodReference.class, "ContentTypeDetectorPort.detect"),
        Arguments.of(StorageInNamedWork.class, "ObjectStoragePort.deleteMany"),
        Arguments.of(StorageThroughAnotherClass.class, "ObjectStoragePort.deleteMany"),
        Arguments.of(StorageInNestedLambda.class, "ObjectStoragePort.deleteMany"),
        Arguments.of(OpaqueSupplier.class, "appel opaque"),
        Arguments.of(OpaqueSupplierInLambdaBody.class, "appel opaque"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("counterExamples")
  @DisplayName(
      "SC-ATTACH-032 — la règle « aucun appel réseau dans une transaction » est probante : chaque contre-exemple est"
          + " refusé")
  void counterExampleIsRejected(Class<?> fixture, String expected) {
    TransactionBodies bodies =
        new TransactionBodies(List.of(fixture.getName(), FixtureHelper.class.getName()));
    assertThat(bodies.violations()).anyMatch(v -> v.contains(expected));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 — témoin : un appel au stockage hors du corps de transaction, dans la même méthode, est permis")
  void storageOutsideTheBodyIsAllowed() {
    TransactionBodies bodies = new TransactionBodies(List.of(StorageOutsideBody.class.getName()));
    assertThat(bodies.creators()).containsExactly(StorageOutsideBody.class.getName());
    assertThat(bodies.violations()).isEmpty();
  }

  static final class StorageInLambda {
    TransactionalWork<Integer> work(ObjectStoragePort storage) {
      return () -> {
        storage.deleteMany(Set.of());
        return 1;
      };
    }
  }

  static final class ThumbnailThroughPrivateHelper {
    TransactionalWork<Object> work(ThumbnailGeneratorPort thumbnails, Path path) {
      return () -> helper(thumbnails, path);
    }

    private Object helper(ThumbnailGeneratorPort thumbnails, Path path) {
      return thumbnails.generate(path, null);
    }
  }

  static final class DetectionThroughMethodReference {
    private ContentTypeDetectorPort detector;

    TransactionalWork<String> work() {
      return this::detect;
    }

    private String detect() {
      return detector.detect(Path.of("x"));
    }
  }

  static final class StorageInNamedWork implements TransactionalWork<Integer> {
    private ObjectStoragePort storage;

    @Override
    public Integer run() {
      storage.deleteMany(Set.of());
      return 1;
    }
  }

  static final class StorageThroughAnotherClass {
    TransactionalWork<Integer> work(ObjectStoragePort storage) {
      return () -> FixtureHelper.delete(storage);
    }
  }

  static final class FixtureHelper {
    static int delete(ObjectStoragePort storage) {
      storage.deleteMany(Set.of());
      return 1;
    }
  }

  static final class StorageInNestedLambda {
    TransactionalWork<Integer> work(ObjectStoragePort storage) {
      return () -> {
        TransactionalWork<Integer> inner =
            () -> {
              storage.deleteMany(Set.of());
              return 1;
            };
        return inner.run();
      };
    }
  }

  static final class OpaqueSupplier {
    TransactionalWork<Object> work(Supplier<Object> anything) {
      return anything::get;
    }
  }

  static final class OpaqueSupplierInLambdaBody {
    TransactionalWork<Object> work(Supplier<Object> anything) {
      return () -> List.of(anything.get());
    }
  }

  static final class StorageOutsideBody {
    TransactionalWork<Integer> work(ObjectStoragePort storage) {
      storage.deleteMany(Set.of());
      TransactionalWork<Integer> body = () -> 1;
      storage.deleteMany(Set.of());
      return body;
    }
  }

  /** Analyse des corps de transaction d'un ensemble de classes compilées. */
  private static final class TransactionBodies {
    private static final String WORK = PORT_OUT + "TransactionalWork";
    private static final Set<String> FORBIDDEN =
        Set.of(
            PORT_OUT + "ObjectStoragePort",
            PORT_OUT + "ThumbnailGeneratorPort",
            PORT_OUT + "ContentTypeDetectorPort");
    private static final List<String> FORBIDDEN_PACKAGES =
        List.of(
            ROOT + ".adapter.out.storage.",
            ROOT + ".adapter.out.image.",
            ROOT + ".adapter.out.detection.",
            "java.net.http.",
            "software.amazon.awssdk.");

    private record Ref(String owner, String name, String descriptor) {}

    private final Map<String, ClassModel> models = new HashMap<>();
    private final Map<String, List<Ref>> rootsByCreator = new HashMap<>();
    private final List<Ref> roots = new ArrayList<>();

    /** Origine fictive des corps : une référence directe est contrôlée comme un appel. */
    private static Ref creation(String creator) {
      return new Ref(creator, "<TransactionalWork>", "");
    }

    TransactionBodies(List<String> names) {
      for (String name : names) {
        String resource = "/" + name.replace('.', '/') + ".class";
        try (InputStream in = ArchitectureT2Test.class.getResourceAsStream(resource)) {
          if (in == null) {
            throw new IllegalStateException("classe introuvable : " + name);
          }
          models.put(name, ClassFile.of().parse(in.readAllBytes()));
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }
      models.forEach((name, model) -> {
        for (MethodModel method : model.methods()) {
          method
              .code()
              .ifPresent(code ->
                  code.forEach(element -> {
                    if (element instanceof InvokeDynamicInstruction indy
                        && WORK.equals(
                            binaryName(indy.typeSymbol().returnType().descriptorString()))) {
                      for (Ref body : handles(indy)) {
                        rootsByCreator.computeIfAbsent(name, k -> new ArrayList<>()).add(body);
                      }
                    }
                  }));
          String simple = method.methodName().stringValue();
          if (("run".equals(simple) && isA(name, WORK))
              || ("inTransaction".equals(simple) && isA(name, PORT_OUT + "UnitOfWorkPort"))) {
            roots.add(new Ref(name, simple, method.methodType().stringValue()));
          }
        }
      });
    }

    Set<String> creators() {
      return rootsByCreator.keySet();
    }

    /** Types dont une méthode est appelée depuis les corps de transaction créés par la classe. */
    Set<String> reachableFrom(String creator) {
      Set<String> owners = new HashSet<>();
      Set<Ref> seen = new HashSet<>();
      rootsByCreator
          .getOrDefault(creator, List.of())
          .forEach(r -> visit(creation(creator), r, seen, owners, new ArrayList<>()));
      return owners;
    }

    List<String> violations() {
      List<String> found = new ArrayList<>();
      Set<Ref> seen = new HashSet<>();
      roots.forEach(r -> walk(r, seen, new HashSet<>(), found));
      rootsByCreator.forEach((creator, bodies) ->
          bodies.forEach(r -> visit(creation(creator), r, seen, new HashSet<>(), found)));
      return found;
    }

    private void walk(Ref ref, Set<Ref> seen, Set<String> owners, List<String> found) {
      if (!seen.add(ref)) {
        return;
      }
      ClassModel model = models.get(ref.owner());
      if (model == null) {
        return;
      }
      for (MethodModel method : model.methods()) {
        if (!method.methodName().equalsString(ref.name())
            || !method.methodType().equalsString(ref.descriptor())) {
          continue;
        }
        method
            .code()
            .ifPresent(code ->
                code.forEach(element -> {
                  if (element instanceof InvokeInstruction call) {
                    visit(
                        ref,
                        new Ref(
                            call.owner().asInternalName().replace('/', '.'),
                            call.name().stringValue(),
                            call.type().stringValue()),
                        seen,
                        owners,
                        found);
                  } else if (element instanceof InvokeDynamicInstruction indy) {
                    handles(indy).forEach(target -> visit(ref, target, seen, owners, found));
                  }
                }));
      }
    }

    private void visit(Ref from, Ref to, Set<Ref> seen, Set<String> owners, List<String> found) {
      owners.add(to.owner());
      String where = from.owner() + "#" + from.name() + " -> " + to.owner() + "." + to.name();
      if (FORBIDDEN.stream().anyMatch(port -> isA(to.owner(), port))
          || FORBIDDEN_PACKAGES.stream().anyMatch(p -> to.owner().startsWith(p))) {
        found.add(where);
        return;
      }
      boolean core =
          from.owner().startsWith(ROOT + ".application.")
              || from.owner().startsWith(ArchitectureT2Test.class.getName());
      if (core
          && (to.owner().startsWith("java.util.function.")
              || "java.lang.Runnable".equals(to.owner())
              || "java.util.concurrent.Callable".equals(to.owner()))) {
        found.add("appel opaque dans une transaction : " + where);
        return;
      }
      if (WORK.equals(to.owner())) {
        return; // les corps sont déjà des racines
      }
      walk(to, seen, owners, found);
      // Appel virtuel ou d'interface : toutes les implémentations analysées.
      boolean dispatched = !to.name().startsWith("<") && !"java.lang.Object".equals(to.owner());
      for (String candidate : models.keySet()) {
        if (dispatched && !candidate.equals(to.owner()) && isA(candidate, to.owner())) {
          walk(new Ref(candidate, to.name(), to.descriptor()), seen, owners, found);
        }
      }
      // Méthode héritée.
      ClassModel owner = models.get(to.owner());
      if (owner != null) {
        owner
            .superclass()
            .ifPresent(parent -> {
              String name = parent.asInternalName().replace('/', '.');
              if (models.containsKey(name)) {
                walk(new Ref(name, to.name(), to.descriptor()), seen, owners, found);
              }
            });
      }
    }

    private boolean isA(String type, String target) {
      if (type.equals(target)) {
        return true;
      }
      ClassModel model = models.get(type);
      if (model == null) {
        return false;
      }
      if (model.superclass().isPresent()
          && isA(model.superclass().get().asInternalName().replace('/', '.'), target)) {
        return true;
      }
      return model.interfaces().stream()
          .anyMatch(i -> isA(i.asInternalName().replace('/', '.'), target));
    }

    private static List<Ref> handles(InvokeDynamicInstruction indy) {
      List<Ref> out = new ArrayList<>();
      for (var argument : indy.bootstrapArgs()) {
        if (argument instanceof DirectMethodHandleDesc handle) {
          out.add(
              new Ref(
                  binaryName(handle.owner().descriptorString()),
                  handle.methodName(),
                  handle.lookupDescriptor()));
        }
      }
      return out;
    }

    private static String binaryName(String descriptor) {
      return descriptor.startsWith("L")
          ? descriptor.substring(1, descriptor.length() - 1).replace('/', '.')
          : descriptor;
    }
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

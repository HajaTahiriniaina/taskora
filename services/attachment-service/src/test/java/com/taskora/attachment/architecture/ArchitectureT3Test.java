package com.taskora.attachment.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.DocumentConverterPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-032 (volet T3) — règles ajoutées par T3 (A-ATT-23, A-ATT-24) : port de conversion dans
 * {@code application.port.out}, {@code java.net.http} confiné à {@code adapter.out.gotenberg},
 * aucun appel à Gotenberg ni au stockage depuis une transaction.
 */
class ArchitectureT3Test {
  private static final String ROOT = "com.taskora.attachment";
  private static final String PORT_OUT = ROOT + ".application.port.out.";
  private static final String TX = ROOT + ".application.tx";
  private static final String GOTENBERG = ROOT + ".adapter.out.gotenberg";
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
      "SC-ATTACH-032 GetAttachmentPreviewUseCase est une interface de application.port.in, implémentée par GetAttachmentPreviewService")
  void useCaseAndService() {
    String port = ROOT + ".application.port.in.GetAttachmentPreviewUseCase";
    String service = ROOT + ".application.service.GetAttachmentPreviewService";
    assertThat(classes.contain(port)).as(port).isTrue();
    assertThat(classes.get(port).isInterface()).isTrue();
    assertThat(classes.contain(service)).as(service).isTrue();
    assertThat(classes.get(service).isAssignableTo(port)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 DocumentConverterPort est une interface de application.port.out, implémentée dans adapter.out.gotenberg")
  void converterPort() {
    JavaClass port = classes.get(PORT_OUT + "DocumentConverterPort");
    assertThat(port.isInterface()).isTrue();
    assertThat(
            classes.stream()
                .filter(c -> c.getPackageName().equals(GOTENBERG))
                .anyMatch(c -> !c.isInterface() && c.isAssignableTo(port.getName())))
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 java.net.http n'est utilisé que par adapter.out.gotenberg, qui l'utilise effectivement")
  void httpClientIsConfined() {
    assertThat(
            classes.stream()
                .filter(c -> c.getPackageName().equals(GOTENBERG))
                .anyMatch(c ->
                    c.getDirectDependenciesFromSelf().stream()
                        .anyMatch(
                            d -> "java.net.http".equals(d.getTargetClass().getPackageName()))))
        .as("adapter.out.gotenberg repose sur java.net.http (A-ATT-24)")
        .isTrue();
    noClasses()
        .that()
        .resideOutsideOfPackage(GOTENBERG + "..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("java.net.http..")
        .check(classes);
  }

  @Test
  @DisplayName("SC-ATTACH-032 la couche application ne dépend pas de java.net.http")
  void applicationWithoutHttp() {
    noClasses()
        .that()
        .resideInAPackage(ROOT + ".application..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("java.net.http..")
        .allowEmptyShould(false)
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 application.tx ne dépend ni de DocumentConverterPort ni de ObjectStoragePort")
  void txWithoutRemotePorts() {
    noClasses()
        .that()
        .resideInAPackage(TX + "..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PORT_OUT + "DocumentConverterPort")
        .orShould()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PORT_OUT + "ObjectStoragePort")
        .check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 adaptateurs de sortie, gotenberg compris, sans dépendance croisée ; aucun cycle")
  void adaptersIndependent() {
    slices().matching(ROOT + ".adapter.out.(*)..").should().notDependOnEachOther().check(classes);
    slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-032 aucun appel, direct ou indirect, à DocumentConverterPort ni à ObjectStoragePort depuis un corps de transaction")
  void noRemoteCallInsideATransaction() {
    assertThat(classes.contain(ROOT + ".application.service.GetAttachmentPreviewService"))
        .as("le service de l'aperçu doit exister pour être analysé")
        .isTrue();
    TransactionBodies bodies =
        new TransactionBodies(classes.stream().map(JavaClass::getName).toList());
    assertThat(bodies.violations()).isEmpty();
  }

  static Stream<Arguments> counterExamples() {
    return Stream.of(
        Arguments.of(ConversionInLambda.class, "DocumentConverterPort.convert"),
        Arguments.of(ConversionThroughHelper.class, "DocumentConverterPort.convert"),
        Arguments.of(PutInLambda.class, "ObjectStoragePort.put"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("counterExamples")
  @DisplayName(
      "SC-ATTACH-032 la règle « ni Gotenberg ni stockage dans une transaction » est probante : contre-exemple refusé")
  void counterExampleIsRejected(Class<?> fixture, String expected) {
    TransactionBodies bodies = new TransactionBodies(List.of(fixture.getName()));
    assertThat(bodies.violations()).anyMatch(v -> v.contains(expected));
  }

  static final class ConversionInLambda {
    TransactionalWork<Integer> work(DocumentConverterPort converter, Path path) {
      return () -> {
        converter.convert(path, "docx", path);
        return 1;
      };
    }
  }

  static final class ConversionThroughHelper {
    TransactionalWork<Integer> work(DocumentConverterPort converter, Path path) {
      return () -> helper(converter, path);
    }

    private int helper(DocumentConverterPort converter, Path path) {
      converter.convert(path, "docx", path);
      return 1;
    }
  }

  static final class PutInLambda {
    TransactionalWork<Integer> work(ObjectStoragePort storage, Path path) {
      return () -> {
        storage.put(null, path, "application/pdf");
        return 1;
      };
    }
  }

  /** Analyse des corps de transaction d'un ensemble de classes compilées. */
  private static final class TransactionBodies {
    private static final String WORK = PORT_OUT + "TransactionalWork";
    private static final Set<String> FORBIDDEN =
        Set.of(
            PORT_OUT + "ObjectStoragePort",
            PORT_OUT + "ThumbnailGeneratorPort",
            PORT_OUT + "ContentTypeDetectorPort",
            PORT_OUT + "DocumentConverterPort");
    private static final List<String> FORBIDDEN_PACKAGES =
        List.of(
            ROOT + ".adapter.out.storage.",
            ROOT + ".adapter.out.image.",
            ROOT + ".adapter.out.detection.",
            ROOT + ".adapter.out.gotenberg.",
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
        try (InputStream in = ArchitectureT3Test.class.getResourceAsStream(resource)) {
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
              || from.owner().startsWith(ArchitectureT3Test.class.getName());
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
}

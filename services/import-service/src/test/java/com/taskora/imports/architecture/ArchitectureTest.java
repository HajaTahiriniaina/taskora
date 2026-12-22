package com.taskora.imports.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.adapter.out.persistence.LegacyClock;
import com.taskora.imports.adapter.out.trello.HttpTrelloClient;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.application.port.out.TransactionalWork;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.application.port.out.UnitOfWorkPort;
import com.taskora.imports.config.ImportProperties;
import com.taskora.imports.domain.trello.TrelloCredentials;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SC-IMPORT-035 (critique) — les cinq règles hexagonales (backend-hexagonal.md §3, règle 4 adaptée
 * par B-ADR-1) et celles d'I-ADR-1 point 4 : domaine sans Spring, JDBC, Jackson ni réseau ; seul
 * {@code adapter.out.trello} ouvre des connexions Internet ; aucun appel réseau dans {@code
 * ..application.tx..} ; {@code org.apache.hc} confiné à l'adaptateur Trello ; {@code RestClient}
 * confiné à {@code adapter.out.internal}.
 *
 * <p>Les règles statiques sont vertes dès T0 (les squelettes les respectent ; les règles
 * transactionnelles portent {@code allowEmptyShould(true)}). Rouges en T0 : les {@code toString()}.
 */
class ArchitectureTest {
  private static final String ROOT = "com.taskora.imports";
  private static final String[] NULLNESS = {"org.checkerframework..", "org.jspecify.."};
  private static final Pattern SSRF_SWITCH =
      Pattern.compile("allow-?list|white-?list|ssrf|allowed[-_]?host");

  static final ArchRule domainIsPure =
      classes()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage(ROOT + ".domain..", "java..", NULLNESS[0], NULLNESS[1])
          .as("SC-IMPORT-035 — règle 1 : domain ne dépend que de domain et du JDK");

  static final ArchRule domainWithoutFrameworks =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.springframework..",
              "jakarta..",
              "com.fasterxml..",
              "tools.jackson..",
              "java.sql..",
              "javax.sql..",
              "java.net..",
              "javax.net..",
              "org.apache.hc..")
          .as(
              "SC-IMPORT-035 — domain sans Spring, JDBC, Jackson, java.net, javax.net ni HttpClient");

  static final ArchRule applicationDependsOnDomainOnly =
      classes()
          .that()
          .resideInAPackage(ROOT + ".application..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".application..", ROOT + ".domain..", "java..", NULLNESS[0], NULLNESS[1])
          .as("SC-IMPORT-035 — règle 2 : application ne dépend que de domain et du JDK");

  static final ArchRule coreIgnoresAdapters =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".adapter..", ROOT + ".config..")
          .as("SC-IMPORT-035 — règle 3 : domain et application ignorent adapters et config");

  static final ArchRule adaptersIndependent =
      slices()
          .matching(ROOT + ".adapter.(*).(*)..")
          .should()
          .notDependOnEachOther()
          .as("SC-IMPORT-035 — règle 3 : aucun adapter n'en appelle un autre directement");

  static final ArchRule jdbcConfined =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.persistence..", ROOT + ".config..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..")
          .as("SC-IMPORT-035 — règle 4 (B-ADR-1) : JDBC seulement dans adapter.out.persistence");

  static final ArchRule noJpa =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("jakarta.persistence..", "org.hibernate..")
          .as("SC-IMPORT-035 — I-ADR-1 point 2 : ni JPA ni Hibernate");

  static final ArchRule noDataRest =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.springframework.data.rest..")
          .orShould()
          .beAnnotatedWith("org.springframework.data.rest.core.annotation.RepositoryRestResource")
          .as("SC-IMPORT-035 — I-ADR-1 point 2 : aucune RepositoryRestResource");

  static final ArchRule noCycles =
      slices()
          .matching(ROOT + ".(*)..")
          .should()
          .beFreeOfCycles()
          .as("SC-IMPORT-035 — règle 5 : aucun cycle");

  static final ArchRule noAdapterCycles =
      slices()
          .matching(ROOT + ".adapter.(**)")
          .should()
          .beFreeOfCycles()
          .as("SC-IMPORT-035 — règle 5 : aucun cycle entre sous-paquets d'adapter");

  static final ArchRule securityDecidesOnRoutedPath =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + "..security..", ROOT + ".config..")
          .should()
          .callMethod(HttpServletRequest.class, "getRequestURI")
          .orShould()
          .callMethod(HttpServletRequest.class, "getServletPath")
          .orShould()
          .callMethod(HttpServletRequest.class, "getPathInfo")
          .allowEmptyShould(true)
          .as(
              "SC-IMPORT-035 — B-ADR-5 point 5 : ni getRequestURI(), ni getServletPath(), ni getPathInfo() dans la sécurité");

  static final ArchRule inTransactionOnlyFromTx =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".application.tx..")
          .should()
          .callMethod(UnitOfWorkPort.class, "inTransaction", TransactionalWork.class)
          .allowEmptyShould(true)
          .as("SC-IMPORT-035 — inTransaction appelé seulement depuis application.tx");

  static final ArchRule txWithoutNetwork =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".application.tx..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter.out.trello..",
              ROOT + ".adapter.out.internal..",
              "java.net..",
              "org.apache.hc..",
              "javax.net..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(TrelloClientPort.class.getName())
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(BoardImportPort.class.getName())
          .allowEmptyShould(true)
          .as("SC-IMPORT-035 — R-I4 : aucun port ni adaptateur réseau dans application.tx");

  static final ArchRule httpClientConfined =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.trello..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.apache.hc..", "javax.net.ssl..")
          .as("SC-IMPORT-035 — org.apache.hc et javax.net.ssl confinés à adapter.out.trello");

  static final ArchRule restClientConfined =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.internal..")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.web.client.RestClient")
          .as("SC-IMPORT-035 — RestClient confiné à adapter.out.internal");

  static final ArchRule noOtherNetworkClient =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("java.net.http..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.web.client.RestTemplate")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
          .orShould()
          .callMethod(java.net.URL.class, "openConnection")
          .orShould()
          .callMethod(java.net.URL.class, "openStream")
          .as(
              "SC-IMPORT-035 — aucun WebClient, RestTemplate, java.net.http.HttpClient ni URL#openConnection");

  static final ArchRule socketsOnlyInTrelloAdapter =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.trello..")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.net.Socket")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.net.HttpURLConnection")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.nio.channels.SocketChannel")
          .as("SC-IMPORT-035 — seul adapter.out.trello ouvre des connexions");

  static final ArchRule trelloBehindPort =
      classes()
          .that()
          .haveFullyQualifiedName(HttpTrelloClient.class.getName())
          .should()
          .implement(TrelloClientPort.class)
          .as("SC-IMPORT-035 — client Trello derrière un port application.port.out");

  static final ArchRule clockBehindPort =
      classes()
          .that()
          .haveFullyQualifiedName(LegacyClock.class.getName())
          .should()
          .implement(LegacyClockPort.class)
          .as("SC-IMPORT-035 — horloge derrière un port application.port.out");

  static final ArchRule trelloAdapterWithoutConfigurationSwitch =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".adapter.out.trello..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".config..")
          .as("SC-IMPORT-035 — la liste blanche ne dépend d'aucune configuration");

  static final ArchRule sensitiveNeverStringified =
      noClasses()
          .should()
          .callMethod(ImportProperties.class, "toString")
          .orShould()
          .callMethod(TrelloCredentials.class, "toString")
          .as("SC-IMPORT-031 — aucun toString() de configuration ni d'identifiants Trello");

  private static final JavaClasses MAIN =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
          .importPackages(ROOT);

  static Stream<Arguments> rules() {
    return Stream.of(
            domainIsPure,
            domainWithoutFrameworks,
            applicationDependsOnDomainOnly,
            coreIgnoresAdapters,
            adaptersIndependent,
            jdbcConfined,
            noJpa,
            noDataRest,
            noCycles,
            noAdapterCycles,
            securityDecidesOnRoutedPath,
            inTransactionOnlyFromTx,
            txWithoutNetwork,
            httpClientConfined,
            restClientConfined,
            noOtherNetworkClient,
            socketsOnlyInTrelloAdapter,
            trelloBehindPort,
            clockBehindPort,
            trelloAdapterWithoutConfigurationSwitch,
            sensitiveNeverStringified)
        .map(r -> Arguments.of(r.getDescription(), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rules")
  @DisplayName("SC-IMPORT-035 règles ArchUnit sur le code principal")
  void rule(String description, ArchRule rule) {
    assertThat(MAIN.containPackage(ROOT + ".domain.trello")).isTrue();
    rule.check(MAIN);
  }

  @Test
  @DisplayName("SC-IMPORT-035 aucune propriété qui désactive la liste blanche ou le filtre SSRF")
  void noAllowlistProperty() {
    List<String> names = new ArrayList<>();
    for (JavaClass javaClass : MAIN) {
      Class<?> type = javaClass.reflect();
      collect(names, type.getAnnotations());
      for (Field f : type.getDeclaredFields()) {
        collect(names, f.getAnnotations());
      }
      for (var m : type.getDeclaredMethods()) {
        collect(names, m.getAnnotations());
        for (Parameter p : m.getParameters()) {
          collect(names, p.getAnnotations());
        }
      }
      for (var c : type.getDeclaredConstructors()) {
        for (Parameter p : c.getParameters()) {
          collect(names, p.getAnnotations());
        }
      }
    }
    assertThat(names).noneMatch(n -> SSRF_SWITCH.matcher(n.toLowerCase(Locale.ROOT)).find());
  }

  private static void collect(List<String> names, Annotation[] annotations) {
    Arrays.stream(annotations)
        .forEach(a -> {
          if (a instanceof Value v) {
            names.add(v.value());
          } else if (a instanceof ConfigurationProperties c) {
            names.add(c.prefix() + " " + c.value());
          }
        });
  }

  @ParameterizedTest(name = "{0} absent du classpath")
  @ValueSource(
      strings = {
        "jakarta.persistence.Entity",
        "org.hibernate.Session",
        "org.springframework.data.rest.core.config.RepositoryRestConfiguration",
        "org.springframework.data.jpa.repository.JpaRepository",
        "com.trello.api.TrelloClient"
      })
  @DisplayName("SC-IMPORT-035 JPA, Spring Data REST et client Trello tiers absents")
  void forbiddenLibrariesAbsent(String className) {
    assertThatThrownBy(() -> Class.forName(className)).isInstanceOf(ClassNotFoundException.class);
  }
}

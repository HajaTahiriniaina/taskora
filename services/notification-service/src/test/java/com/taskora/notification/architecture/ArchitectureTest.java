package com.taskora.notification.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.adapter.out.persistence.LegacyClock;
import com.taskora.notification.adapter.out.push.HttpPushGateway;
import com.taskora.notification.adapter.out.push.VapidKeys;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.application.port.out.TransactionalWork;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.config.NotificationProperties;
import com.taskora.notification.domain.model.EndpointAllowlist;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.support.Sentinels;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.file.Path;
import java.time.ZoneId;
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
 * SC-NOTIF-018 (critique) — les cinq règles hexagonales (backend-hexagonal.md §3, règle 4 adaptée
 * par B-ADR-1) et celles de N-ADR-1. SC-NOTIF-017 : aucun {@code toString()} d'objet portant une
 * valeur sensible appelé, et ce {@code toString()} ne contient aucune valeur.
 *
 * <p>Les règles statiques sont vertes dès T0 (les squelettes les respectent ; les règles
 * transactionnelles portent {@code allowEmptyShould(true)}). Rouges en T0 : les {@code toString()}.
 */
class ArchitectureTest {
  private static final String ROOT = "com.taskora.notification";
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
          .as("SC-NOTIF-018 — règle 1 : domain ne dépend que de domain et du JDK");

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
              "java.net.http..",
              "org.apache.hc..",
              "javax.crypto..",
              "javax.net..")
          .as(
              "SC-NOTIF-018 — domain sans Spring, JDBC, Jackson, java.net.http, HttpClient ni"
                  + " cryptographie");

  static final ArchRule applicationDependsOnDomainOnly =
      classes()
          .that()
          .resideInAPackage(ROOT + ".application..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".application..", ROOT + ".domain..", "java..", NULLNESS[0], NULLNESS[1])
          .as("SC-NOTIF-018 — règle 2 : application ne dépend que de domain et du JDK");

  static final ArchRule coreIgnoresAdapters =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".adapter..", ROOT + ".config..")
          .as("SC-NOTIF-018 — règle 3 : domain et application ignorent adapters et config");

  static final ArchRule adaptersIndependent =
      slices()
          .matching(ROOT + ".adapter.(*).(*)..")
          .should()
          .notDependOnEachOther()
          .as("SC-NOTIF-018 — règle 3 : aucun adapter n'en appelle un autre directement");

  static final ArchRule jdbcConfined =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.persistence..", ROOT + ".config..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..")
          .as("SC-NOTIF-018 — règle 4 (B-ADR-1) : JDBC seulement dans adapter.out.persistence");

  static final ArchRule noJpa =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("jakarta.persistence..", "org.hibernate..")
          .as("SC-NOTIF-018 — N-ADR-1 point 2 : ni JPA ni Hibernate");

  static final ArchRule noDataRest =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.springframework.data.rest..")
          .orShould()
          .beAnnotatedWith("org.springframework.data.rest.core.annotation.RepositoryRestResource")
          .as("SC-NOTIF-018 — N-ADR-1 point 5 : aucune RepositoryRestResource");

  static final ArchRule noCycles =
      slices()
          .matching(ROOT + ".(*)..")
          .should()
          .beFreeOfCycles()
          .as("SC-NOTIF-018 — règle 5 : aucun cycle");

  static final ArchRule noAdapterCycles =
      slices()
          .matching(ROOT + ".adapter.(**)")
          .should()
          .beFreeOfCycles()
          .as("SC-NOTIF-018 — règle 5 : aucun cycle entre sous-paquets d'adapter");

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
              "SC-NOTIF-018 — B-ADR-5 point 5 : ni getRequestURI(), ni getServletPath(), ni"
                  + " getPathInfo() dans la sécurité");

  static final ArchRule inTransactionOnlyFromTx =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".application.tx..")
          .should()
          .callMethod(UnitOfWorkPort.class, "inTransaction", TransactionalWork.class)
          .allowEmptyShould(true)
          .as("SC-NOTIF-018 — inTransaction appelé seulement depuis application.tx");

  static final ArchRule txWithoutNetwork =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".application.tx..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              ROOT + ".adapter.out.push..", "java.net..", "org.apache.hc..", "javax.net..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PushGatewayPort.class.getName())
          .allowEmptyShould(true)
          .as(
              "SC-NOTIF-018 — aucun port ni adaptateur réseau dans application.tx (aucun envoi"
                  + " push dans une transaction)");

  static final ArchRule cryptoConfined =
      noClasses()
          .that()
          .resideOutsideOfPackages(ROOT + ".adapter.out.push..", ROOT + ".config..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("javax.crypto..", "java.security.spec..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.security.KeyFactory")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.security.Signature")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("java.security.KeyPairGenerator")
          .as("SC-NOTIF-018 — cryptographie confinée à adapter.out.push et config");

  static final ArchRule httpClientConfined =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.push..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.apache.hc..")
          .as("SC-NOTIF-018 — Apache HttpClient confiné à adapter.out.push");

  static final ArchRule noOtherNetworkClient =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("java.net.http..")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName("org.springframework.web.client.RestClient")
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
          .as("SC-NOTIF-018 — la seule sortie réseau est HttpPushGateway");

  static final ArchRule pushBehindPort =
      classes()
          .that()
          .haveFullyQualifiedName(HttpPushGateway.class.getName())
          .should()
          .implement(PushGatewayPort.class)
          .as("SC-NOTIF-018 — envoi push derrière un port application.port.out");

  static final ArchRule clockBehindPort =
      classes()
          .that()
          .haveFullyQualifiedName(LegacyClock.class.getName())
          .should()
          .implement(LegacyClockPort.class)
          .as("SC-NOTIF-018 — horloge derrière un port application.port.out");

  static final ArchRule allowlistWithoutConfiguration =
      noClasses()
          .that()
          .haveFullyQualifiedName(EndpointAllowlist.class.getName())
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".config..", "org.springframework..")
          .as("SC-NOTIF-018 — la liste blanche ne dépend d'aucune configuration");

  static final ArchRule sensitiveNeverStringified =
      noClasses()
          .should()
          .callMethod(NotificationProperties.class, "toString")
          .orShould()
          .callMethod(VapidKeys.class, "toString")
          .orShould()
          .callMethod(PushTarget.class, "toString")
          .as("SC-NOTIF-017 — aucun toString() de configuration, de clés ni de souscription");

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
            cryptoConfined,
            httpClientConfined,
            noOtherNetworkClient,
            pushBehindPort,
            clockBehindPort,
            allowlistWithoutConfiguration,
            sensitiveNeverStringified)
        .map(r -> Arguments.of(r.getDescription(), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rules")
  @DisplayName("SC-NOTIF-018 règles ArchUnit sur le code principal")
  void rule(String description, ArchRule rule) {
    assertThat(MAIN.containPackage(ROOT + ".domain.model")).isTrue();
    rule.check(MAIN);
  }

  @Test
  @DisplayName("SC-NOTIF-018 EndpointAllowlist n'a aucun constructeur public ni état modifiable")
  void allowlistClosed() {
    assertThat(EndpointAllowlist.class.getConstructors()).isEmpty();
    for (Field f : EndpointAllowlist.class.getDeclaredFields()) {
      if (!f.isSynthetic()) {
        assertThat(Modifier.isFinal(f.getModifiers())).as(f.getName()).isTrue();
      }
    }
  }

  @Test
  @DisplayName("SC-NOTIF-018 aucune propriété qui désactive la liste blanche ou le filtre SSRF")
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

  @Test
  @DisplayName(
      "SC-NOTIF-017 toString() de NotificationProperties et de PushTarget sans aucune valeur")
  void toStringWithoutValues() {
    NotificationProperties p =
        new NotificationProperties(
            "jdbc:mariadb://" + Sentinels.ENDPOINT_PATH + ":3306/taskora",
            "notification",
            Sentinels.DB_PASSWORD,
            ZoneId.of("Europe/Paris"),
            Sentinels.VAPID.publicKey(),
            Sentinels.VAPID.privateKey(),
            Sentinels.SUBJECT,
            Sentinels.INTERNAL_SECRET,
            Path.of("/run/taskora/jwt/public.pem"),
            false);
    PushTarget t =
        new PushTarget(
            7,
            "https://fcm.googleapis.com/" + Sentinels.ENDPOINT_PATH,
            "sentinelle-p256dh",
            "sentinelle-auth");
    for (String text : new String[] {p.toString(), t.toString()}) {
      assertThat(text).isNotBlank();
      for (String secret : Sentinels.secrets()) {
        assertThat(text).doesNotContain(secret);
      }
      assertThat(text)
          .doesNotContain("sentinelle-p256dh")
          .doesNotContain("sentinelle-auth")
          .doesNotContain(Sentinels.VAPID.publicKey())
          .doesNotContain(Sentinels.SUBJECT);
    }
  }

  @ParameterizedTest(name = "{0} absent du classpath")
  @ValueSource(
      strings = {
        "jakarta.persistence.Entity",
        "org.hibernate.Session",
        "org.springframework.data.rest.core.config.RepositoryRestConfiguration",
        "org.springframework.data.jpa.repository.JpaRepository",
        "nl.martijndwars.webpush.PushService"
      })
  @DisplayName("SC-NOTIF-018 JPA, Spring Data REST et bibliothèque Web Push tierce absents")
  void forbiddenLibrariesAbsent(String className) {
    assertThatThrownBy(() -> Class.forName(className)).isInstanceOf(ClassNotFoundException.class);
  }
}

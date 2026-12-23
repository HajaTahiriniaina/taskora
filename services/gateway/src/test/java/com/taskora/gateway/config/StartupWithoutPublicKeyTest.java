package com.taskora.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.TestKeys;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * G-ADR-9 — refus de démarrer si la clé publique est absente ou illisible : la gateway ne doit
 * jamais accepter des requêtes sans pouvoir valider les jetons. Aucune erreur ne cite le contenu de
 * la clé. Un démarrage avec une clé correcte sert de témoin.
 */
class StartupWithoutPublicKeyTest {
  private static final GatewayFixture FIXTURE = GatewayFixture.create(java.util.Map.of());

  @TempDir Path dir;

  private static Class<?> applicationClass() throws ClassNotFoundException {
    return Class.forName("com.taskora.gateway.GatewayApplication");
  }

  private ConfigurableApplicationContext start(String keyPath) throws Exception {
    Class<?> app = applicationClass();
    // En ARGUMENTS : « properties(…) » ne pose que des valeurs par défaut, qu'application.yml
    // écrase (server.port: 8080, le port de la pile de production).
    List<String> args = new ArrayList<>();
    args.add("--server.port=0");
    args.add("--server.address=127.0.0.1");
    args.add("--GATEWAY_UPSTREAMS_FILE=" + FIXTURE.upstreamsFile);
    args.add("--GATEWAY_UPSTREAMS_POLL=100ms");
    if (keyPath != null) {
      args.add("--JWT_PUBLIC_KEY_PATH=" + keyPath);
    }
    return new SpringApplicationBuilder(app)
        .web(WebApplicationType.REACTIVE)
        .run(args.toArray(String[]::new));
  }

  @Test
  @DisplayName("G-ADR-9 — témoin : avec une clé publique valable la gateway démarre")
  void startsWithAValidKey() throws Exception {
    Path key = TestKeys.write(dir, "ok.pem", TestKeys.generate().publicPemText());

    try (ConfigurableApplicationContext context = start(key.toString())) {
      assertThat(context.isRunning()).isTrue();
    }
  }

  @Test
  @DisplayName("G-ADR-9 — chemin de clé non configuré : démarrage refusé")
  void refusesWhenKeyPathIsNotConfigured() throws Exception {
    applicationClass();

    assertThatThrownBy(() -> start(null)).isInstanceOf(Exception.class);
  }

  @Test
  @DisplayName("G-ADR-9 — fichier de clé absent : démarrage refusé")
  void refusesWhenKeyFileIsMissing() throws Exception {
    applicationClass();

    assertThatThrownBy(() -> start(dir.resolve("absent.pem").toString()))
        .isInstanceOf(Exception.class);
  }

  @Test
  @DisplayName("G-ADR-9 — fichier de clé vide : démarrage refusé")
  void refusesWhenKeyFileIsEmpty() throws Exception {
    Path key = TestKeys.write(dir, "empty.pem", "");
    applicationClass();

    assertThatThrownBy(() -> start(key.toString())).isInstanceOf(Exception.class);
  }

  @Test
  @DisplayName("G-ADR-9 — contenu non PEM : démarrage refusé, sans écho du contenu dans l'erreur")
  void refusesGarbageWithoutEchoingIt() throws Exception {
    String marker = "CONTENUSECRETDELACLE0123456789";
    Path key =
        TestKeys.write(
            dir,
            "garbage.pem",
            "-----BEGIN PUBLIC KEY-----\n" + marker + "\n-----END PUBLIC KEY-----\n");
    applicationClass();

    assertThatThrownBy(() -> start(key.toString()))
        .isInstanceOf(Exception.class)
        .satisfies(e -> assertThat(stackText(e)).doesNotContain(marker));
  }

  @Test
  @DisplayName(
      "G-ADR-9 — une clé PRIVÉE à la place de la publique : démarrage refusé, sans écho de la clé")
  void refusesAPrivateKey() throws Exception {
    TestKeys keys = TestKeys.generate();
    Path key = TestKeys.write(dir, "private.pem", keys.privatePemText());
    String body = keys.privatePemText().lines().skip(1).findFirst().orElseThrow();
    applicationClass();

    assertThatThrownBy(() -> start(key.toString()))
        .isInstanceOf(Exception.class)
        .satisfies(e -> assertThat(stackText(e)).doesNotContain(body));
  }

  private static String stackText(Throwable t) {
    StringBuilder sb = new StringBuilder();
    for (Throwable c = t; c != null; c = c.getCause()) {
      sb.append(c).append('\n');
    }
    return sb.toString();
  }
}

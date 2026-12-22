package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.adapter.in.cli.VapidFingerprintCommandRunner.Refused;
import com.taskora.notification.adapter.in.cli.VapidFingerprintCommandRunner.Settings;
import com.taskora.notification.domain.model.EndpointHash;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-025 : mode empreinte VAPID, sans processus ni base (le volet processus est en IT). */
class VapidFingerprintCommandRunnerTest {

  private static final String PUBLIC_KEY = "BTestPublicKeyOnly-0123456789";

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final ByteArrayOutputStream err = new ByteArrayOutputStream();

  private int run(java.util.function.Supplier<Settings> settings) {
    return VapidFingerprintCommandRunner.run(
        settings,
        new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8));
  }

  private String stdout() {
    return out.toString(StandardCharsets.UTF_8);
  }

  private String stderr() {
    return err.toString(StandardCharsets.UTF_8);
  }

  @Test
  @DisplayName("SC-NOTIF-025 le mode n'est demandé que par l'argument exact")
  void requestedOnlyByExactArgument() {
    assertThat(
            VapidFingerprintCommandRunner.requested("--x", VapidFingerprintCommandRunner.MODE_ARG))
        .isTrue();
    assertThat(VapidFingerprintCommandRunner.requested("--notification.vapid-fingerprint=1", "-x"))
        .isFalse();
    assertThat(VapidFingerprintCommandRunner.requested()).isFalse();
  }

  @Test
  @DisplayName("SC-NOTIF-025 configuré : deux lignes, SHA-256 de la chaîne publique, code 0")
  void configured() {
    int code = run(() -> new Settings(true, PUBLIC_KEY));

    assertThat(code).isZero();
    assertThat(stdout())
        .isEqualTo(
            "vapid.configured=true"
                + System.lineSeparator()
                + "vapid.publicKey.sha256="
                + EndpointHash.of(PUBLIC_KEY)
                + System.lineSeparator());
    assertThat(stdout()).doesNotContain(PUBLIC_KEY);
    assertThat(stderr()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-025 non configuré : false et le SHA-256 de la chaîne vide, code 0")
  void notConfigured() {
    int code = run(() -> new Settings(false, null));

    assertThat(code).isZero();
    assertThat(stdout())
        .contains("vapid.configured=false")
        .contains("vapid.publicKey.sha256=" + EndpointHash.of(""));
    assertThat(stderr()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-025 configuration refusée : message de la validation sur stderr, code 1")
  void refused() {
    int code =
        run(() -> {
          throw new Refused("paire VAPID incohérente");
        });

    assertThat(code).isEqualTo(1);
    assertThat(stdout()).isEmpty();
    assertThat(stderr().strip()).isEqualTo("paire VAPID incohérente");
  }

  @Test
  @DisplayName("SC-NOTIF-025 erreur technique : seul le nom de la classe est écrit, code 1")
  void technicalError() {
    int code =
        run(() -> {
          throw new IllegalStateException("secret-de-test-a-ne-pas-fuiter");
        });

    assertThat(code).isEqualTo(1);
    assertThat(stdout()).isEmpty();
    assertThat(stderr())
        .contains("IllegalStateException")
        .doesNotContain("secret-de-test-a-ne-pas-fuiter");
  }
}

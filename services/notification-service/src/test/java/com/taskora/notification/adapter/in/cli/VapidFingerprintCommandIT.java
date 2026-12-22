package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.FingerprintJvm;
import com.taskora.notification.support.Sentinels;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-NOTIF-025 (critique, volet code) et SC-PUSH-010 — mode {@code
 * --notification.vapid-fingerprint} lancé dans une JVM fille (environnement vidé, clés générées),
 * N-ADR-12 point 7.
 */
class VapidFingerprintCommandIT {
  private static final long TIMEOUT_SECONDS = 60;

  private static String sha256(String text) throws NoSuchAlgorithmException {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }

  private static FingerprintJvm.Result run(Map<String, String> env) {
    FingerprintJvm.Result r = FingerprintJvm.run(env, TIMEOUT_SECONDS);
    assertThat(r.timedOut()).as("la commande doit se terminer seule").isFalse();
    return r;
  }

  private static void assertExactOutput(
      FingerprintJvm.Result r, boolean configured, String publicKey)
      throws NoSuchAlgorithmException {
    assertThat(r.exitCode()).as(r.all()).isZero();
    assertThat(r.stdout().lines().toList())
        .containsExactly(
            "vapid.configured=" + configured, "vapid.publicKey.sha256=" + sha256(publicKey));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-025 configuré : exactement deux lignes, SHA-256 de la chaîne configurée, code 0")
  void configured() throws NoSuchAlgorithmException {
    assertExactOutput(run(Sentinels.baseEnv()), true, Sentinels.VAPID.publicKey());
  }

  @Test
  @DisplayName(
      "SC-PUSH-010 une autre paire conservée : l'empreinte est celle de sa chaîne publique")
  void otherPair() throws NoSuchAlgorithmException {
    EcKeys.VapidStrings pair = EcKeys.VapidStrings.generate();
    Map<String, String> env = Sentinels.baseEnv();
    env.put("VAPID_PUBLIC_KEY", pair.publicKey());
    env.put("VAPID_PRIVATE_KEY", pair.privateKey());
    assertExactOutput(run(env), true, pair.publicKey());
  }

  @Test
  @DisplayName("SC-NOTIF-025 non configuré : vapid.configured=false et le SHA-256 de \"\", code 0")
  void notConfigured() throws NoSuchAlgorithmException {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("VAPID_PUBLIC_KEY", "");
    env.put("VAPID_PRIVATE_KEY", "");
    assertExactOutput(run(env), false, "");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-025 ni clé publique, ni clé privée, ni sujet, ni secret dans les deux sorties")
  void nothingSensitive() throws NoSuchAlgorithmException {
    FingerprintJvm.Result r = run(Sentinels.baseEnv());
    assertExactOutput(r, true, Sentinels.VAPID.publicKey());
    assertThat(r.all())
        .doesNotContain(Sentinels.VAPID.publicKey())
        .doesNotContain(Sentinels.VAPID.privateKey())
        .doesNotContain(Sentinels.SUBJECT)
        .doesNotContain(Sentinels.DB_PASSWORD)
        .doesNotContain(Sentinels.INTERNAL_SECRET);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-025 paire incohérente : code 1, message de ConfigurationGuard, aucune valeur")
  void mismatchedPair() throws NoSuchAlgorithmException {
    // Témoin : sans le mode, un refus de démarrage donnerait déjà le code 1.
    assertExactOutput(run(Sentinels.baseEnv()), true, Sentinels.VAPID.publicKey());
    EcKeys.VapidStrings other = EcKeys.VapidStrings.generate();
    Map<String, String> env = Sentinels.baseEnv();
    env.put("VAPID_PRIVATE_KEY", other.privateKey());
    FingerprintJvm.Result r = run(env);
    assertThat(r.exitCode()).isEqualTo(1);
    assertThat(r.all())
        .contains("VAPID_PUBLIC_KEY ne correspond pas à VAPID_PRIVATE_KEY.")
        .doesNotContain("vapid.publicKey.sha256=")
        .doesNotContain(Sentinels.VAPID.publicKey())
        .doesNotContain(other.privateKey())
        .doesNotContain(other.publicKey())
        .doesNotContain(Sentinels.SUBJECT);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-025 aucune connexion à la base : URL vers un port témoin, 0 connexion, code 0")
  void noDatabaseConnection() throws IOException, NoSuchAlgorithmException {
    AtomicInteger connections = new AtomicInteger();
    try (ServerSocket witness = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
      Thread acceptor =
          Thread.ofVirtual()
              .start(() -> {
                while (!witness.isClosed()) {
                  try (Socket ignored = witness.accept()) {
                    connections.incrementAndGet();
                  } catch (IOException e) {
                    return;
                  }
                }
              });
      Map<String, String> env = Sentinels.baseEnv();
      env.put(
          "NOTIFICATION_DB_URL", "jdbc:mariadb://127.0.0.1:" + witness.getLocalPort() + "/taskora");
      FingerprintJvm.Result r = run(env);
      assertExactOutput(r, true, Sentinels.VAPID.publicKey());
      assertThat(connections).hasValue(0);
      assertThat(r.all()).doesNotContain(List.of("jdbc:mariadb").getFirst());
      acceptor.interrupt();
    }
  }
}

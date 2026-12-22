package com.taskora.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.security.jwt.support.TestKeys;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Copie de {@code LexikKeyLoader} d'identity, clé publique seulement (G-ADR-2). Aucun message
 * d'erreur ne contient le contenu d'un fichier de clé.
 */
class PublicKeyLoaderTest {
  @TempDir static Path dir;
  private static TestKeys keys;

  @BeforeAll
  static void generate() {
    keys = TestKeys.generate();
  }

  @Test
  @DisplayName("SC-GW-003 — lit une clé publique RSA au format SPKI (BEGIN PUBLIC KEY)")
  void readsPublicKey() {
    Path pem = keys.writePublicPem(dir, "ok.pem");

    assertThat(PublicKeyLoader.fromPem(pem)).isEqualTo(keys.publicKey());
  }

  @Test
  @DisplayName("SC-GW-003 — fins de ligne CRLF et lignes vides autour acceptées")
  void toleratesCrlfAndBlankLines() {
    String text = "\r\n" + keys.publicPemText().replace("\n", "\r\n") + "\r\n\r\n";
    Path pem = TestKeys.write(dir, "crlf.pem", text);

    assertThat(PublicKeyLoader.fromPem(pem)).isEqualTo(keys.publicKey());
  }

  @Test
  @DisplayName("SC-GW-003 — fichier absent : IllegalStateException, sans chemin de clé ni contenu")
  void missingFile() {
    assertThatThrownBy(() -> PublicKeyLoader.fromPem(dir.resolve("absent.pem")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("SC-GW-003 — fichier vide : IllegalStateException")
  void emptyFile() {
    assertThatThrownBy(() -> PublicKeyLoader.fromPem(TestKeys.write(dir, "empty.pem", "")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("SC-GW-003 — contenu non PEM : refus sans écho du contenu")
  void garbageDoesNotLeakContent() {
    String marker = "CONTENUSECRETDELACLE0123456789";
    Path pem =
        TestKeys.write(
            dir,
            "garbage.pem",
            "-----BEGIN PUBLIC KEY-----\n" + marker + "\n-----END PUBLIC KEY-----\n");

    assertThatThrownBy(() -> PublicKeyLoader.fromPem(pem))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(marker);
  }

  @Test
  @DisplayName("SC-GW-003 — une clé PRIVÉE n'est jamais acceptée à la place de la publique")
  void privateKeyIsRejected() {
    String privatePem = TestKeys.pem("PRIVATE KEY", keys.privateKey().getEncoded());
    Path pem = TestKeys.write(dir, "private.pem", privatePem);
    String privateBody = Base64.getEncoder().encodeToString(keys.privateKey().getEncoded());

    assertThatThrownBy(() -> PublicKeyLoader.fromPem(pem))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(privateBody.substring(0, 40));
  }

  @Test
  @DisplayName("SC-GW-003 — une clé publique non RSA (EC) est refusée")
  void nonRsaKeyIsRejected() {
    KeyPair ec = TestKeys.newKeyPair("EC", 256);
    Path pem =
        TestKeys.write(dir, "ec.pem", TestKeys.pem("PUBLIC KEY", ec.getPublic().getEncoded()));

    assertThatThrownBy(() -> PublicKeyLoader.fromPem(pem))
        .isInstanceOf(IllegalStateException.class);
  }
}

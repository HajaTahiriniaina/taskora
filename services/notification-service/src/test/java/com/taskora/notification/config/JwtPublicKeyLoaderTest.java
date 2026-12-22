package com.taskora.notification.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC-NOTIF-018 (cryptographie confinée à {@code ..config..}) et N-ADR-11 point 1 — chargement de la
 * clé <b>publique</b> RSA de {@code JWT_PUBLIC_KEY_PATH} : paire générée par le test, aucune clé
 * réelle ; échec sans contenu de clé ni chemin dans le message. Rouge tant que {@link
 * JwtPublicKeyLoader} n'est pas écrit.
 */
class JwtPublicKeyLoaderTest {
  @TempDir Path tmp;

  private static String pem(String label, byte[] der) {
    return "-----BEGIN "
        + label
        + "-----\n"
        + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
        + "\n-----END "
        + label
        + "-----\n";
  }

  private static KeyPair pair(String algorithm, int size) throws GeneralSecurityException {
    KeyPairGenerator g = KeyPairGenerator.getInstance(algorithm);
    g.initialize(size);
    return g.generateKeyPair();
  }

  @Test
  @DisplayName("SC-NOTIF-018 PEM « BEGIN PUBLIC KEY » RSA : la clé publique est rendue")
  void loadsPublicKey() throws Exception {
    KeyPair pair = pair("RSA", 2048);
    Path file =
        Files.writeString(
            tmp.resolve("public.pem"), pem("PUBLIC KEY", pair.getPublic().getEncoded()));
    RSAPublicKey key = JwtPublicKeyLoader.load(file);
    assertThat(key.getModulus()).isEqualTo(((RSAPublicKey) pair.getPublic()).getModulus());
    assertThat(key.getPublicExponent())
        .isEqualTo(((RSAPublicKey) pair.getPublic()).getPublicExponent());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 fichier absent : IllegalStateException, sans le chemin dans le message")
  void missingFile() {
    Path file = tmp.resolve("absent.pem");
    assertThatThrownBy(() -> JwtPublicKeyLoader.load(file))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(tmp.toString());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-018 contenu qui n'est pas une clé publique PEM (texte, clé privée RSA, clé publique"
          + " EC) : refusé, sans aucun contenu de clé dans le message")
  void refusesAnythingButAnRsaPublicKey() throws Exception {
    KeyPair rsa = pair("RSA", 2048);
    KeyPair ec = pair("EC", 256);
    String privatePem = pem("PRIVATE KEY", rsa.getPrivate().getEncoded());
    String[] contents = {
      "pas une clé",
      "",
      privatePem,
      pem("PUBLIC KEY", ec.getPublic().getEncoded()),
      pem("PUBLIC KEY", "!!pas du base64!!".getBytes(StandardCharsets.US_ASCII))
    };
    for (int i = 0; i < contents.length; i++) {
      Path file = writeFile("mauvais" + i + ".pem", contents[i]);
      assertThatThrownBy(() -> JwtPublicKeyLoader.load(file))
          .as("contenu %d", i)
          .isInstanceOf(IllegalStateException.class)
          .satisfies(e -> {
            assertThat(String.valueOf(e.getMessage()))
                .doesNotContain("MII")
                .doesNotContain("BEGIN");
            assertThat(String.valueOf(e.getMessage())).doesNotContain(tmp.toString());
          });
    }
  }

  private Path writeFile(String name, String content) throws IOException {
    return Files.writeString(tmp.resolve(name), content);
  }
}

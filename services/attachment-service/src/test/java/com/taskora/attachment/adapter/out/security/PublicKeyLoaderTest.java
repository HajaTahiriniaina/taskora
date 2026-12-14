package com.taskora.attachment.adapter.out.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-ATTACH-039 — {@link PublicKeyLoader} : clé publique RSA PEM seule, refus sans contenu. */
class PublicKeyLoaderTest {
  private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
  private static final String END = "-----END PUBLIC KEY-----";

  @TempDir Path tmp;

  private static PublicKey generate(String algorithm, int size) throws GeneralSecurityException {
    KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
    generator.initialize(size);
    return generator.generateKeyPair().getPublic();
  }

  private static String pem(byte[] der) {
    return BEGIN + "\n" + Base64.getMimeEncoder().encodeToString(der) + "\n" + END + "\n";
  }

  private Path file(String content) throws IOException {
    return Files.writeString(tmp.resolve("public.pem"), content);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — PEM RSA valide : même clé, texte hors des délimiteurs ignoré")
  void validKey() throws Exception {
    PublicKey key = generate("RSA", 2048);
    assertThat(PublicKeyLoader.load(file("commentaire\n" + pem(key.getEncoded())))).isEqualTo(key);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — fichier absent : « clé publique illisible », cause conservée")
  void missingFile() {
    assertThatThrownBy(() -> PublicKeyLoader.load(tmp.resolve("absent.pem")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("JWT_PUBLIC_KEY_PATH : clé publique illisible")
        .hasCauseInstanceOf(IOException.class);
  }

  @ParameterizedTest(name = "[{index}]")
  @ValueSource(
      strings = {
        "",
        "-----END PUBLIC KEY-----",
        "-----BEGIN PUBLIC KEY-----\nQUJD",
        "-----END PUBLIC KEY-----\n-----BEGIN PUBLIC KEY-----",
        "-----BEGIN PRIVATE KEY-----\nQUJD\n-----END PRIVATE KEY-----"
      })
  @DisplayName("SC-ATTACH-039 — sans bloc BEGIN/END PUBLIC KEY dans l'ordre : refus")
  void noPublicKeyBlock(String content) throws IOException {
    Path path = file(content);
    assertThatThrownBy(() -> PublicKeyLoader.load(path))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("JWT_PUBLIC_KEY_PATH : fichier sans clé publique PEM (BEGIN PUBLIC KEY)");
  }

  @Test
  @DisplayName("SC-ATTACH-039 — base64 illisible, DER invalide ou clé EC : « clé RSA invalide »")
  void invalidKey() throws Exception {
    for (String content :
        new String[] {
          BEGIN + "\nA\n" + END, pem(new byte[] {1, 2, 3}), pem(generate("EC", 256).getEncoded())
        }) {
      Path path = file(content);
      assertThatThrownBy(() -> PublicKeyLoader.load(path))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("JWT_PUBLIC_KEY_PATH : clé publique RSA invalide");
    }
  }
}

package com.taskora.identity.adapter.out.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.RefreshToken;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-MOB-021 : 256 bits aléatoires, empreinte SHA-256. */
class SecureRandomRefreshTokensTest {
  private final SecureRandomRefreshTokens tokens = new SecureRandomRefreshTokens();

  @Test
  @DisplayName(
      "SC-MOB-021 32 octets en base64url, relus par le domaine, jamais deux fois les mêmes")
  void generates256Bits() {
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < 1_000; i++) {
      RefreshToken token = tokens.generate();
      assertThat(Base64.getUrlDecoder().decode(token.value())).hasSize(32);
      assertThat(RefreshToken.parse(token.value())).contains(token);
      assertThat(seen.add(token.value())).isTrue();
    }
  }

  @Test
  @DisplayName("SC-MOB-021 empreinte : SHA-256 du texte, en hexadécimal (vecteur NIST « abc »)")
  void sha256() {
    String abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    assertThat(tokens.fingerprint(new RefreshToken("abc")).hex()).isEqualTo(abc);
    assertThat(tokens.fingerprint(new HashedPassword("abc")).hex()).isEqualTo(abc);
  }
}

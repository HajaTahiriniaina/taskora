package com.taskora.identity.adapter.out.security;

import com.taskora.identity.application.port.out.RefreshTokenPort;
import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.RefreshToken;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 32 octets de SecureRandom en base64url. Un SHA-256 sans sel suffit : 256 bits aléatoires ne se
 * devinent pas, et la recherche se fait par empreinte exacte.
 */
public class SecureRandomRefreshTokens implements RefreshTokenPort {
  private static final int TOKEN_BYTES = 32;

  private final SecureRandom random = new SecureRandom();

  @Override
  public RefreshToken generate() {
    byte[] bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    return new RefreshToken(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
  }

  @Override
  public Fingerprint fingerprint(RefreshToken token) {
    return sha256(token.value());
  }

  @Override
  public Fingerprint fingerprint(HashedPassword password) {
    return sha256(password.value());
  }

  private static Fingerprint sha256(String value) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return new Fingerprint(HexFormat.of().formatHex(digest));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponible", e);
    }
  }
}

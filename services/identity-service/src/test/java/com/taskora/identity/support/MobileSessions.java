package com.taskora.identity.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Corps et empreintes des sessions mobiles (lot 2), sans code de production. */
public final class MobileSessions {
  public static final String REFRESH = "/api/auth/refresh";
  public static final String LOGOUT = "/api/auth/logout";

  private MobileSessions() {}

  public static String loginBody(String email, String password) {
    return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\",\"refresh\":true}";
  }

  public static String tokenBody(String refreshToken) {
    return "{\"refreshToken\":\"" + refreshToken + "\"}";
  }

  public static String sha256(String value) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}

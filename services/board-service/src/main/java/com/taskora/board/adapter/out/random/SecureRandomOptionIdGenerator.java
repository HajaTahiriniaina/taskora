package com.taskora.board.adapter.out.random;

import com.taskora.board.application.port.out.OptionIdGeneratorPort;
import java.security.SecureRandom;
import java.util.HexFormat;

/** {@code bin2hex(random_bytes(4))} : 4 octets aléatoires en 8 hexadécimaux minuscules. */
public class SecureRandomOptionIdGenerator implements OptionIdGeneratorPort {
  private static final int BYTES = 4;

  private final SecureRandom random = new SecureRandom();

  @Override
  public String next() {
    byte[] bytes = new byte[BYTES];
    random.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }
}

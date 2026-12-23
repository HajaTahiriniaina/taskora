package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-013, partie G1 (G-ADR-16, P-G1-2) : un jeton avec ou sans « kid » est accepté. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KidHeaderToleratedTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private static String encode(String json) {
    return B64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  @ParameterizedTest(name = "kid = [{0}]")
  @ValueSource(strings = {"", "NzbLsXh8uDCcd-6MNwXF4W_7noWXFZAfHkxZsRGC9Xs", "inconnu"})
  @DisplayName("SC-GW-013 — jeton signé par la clé, avec ou sans kid : relayé")
  void tokenWithOrWithoutKidIsAccepted(String kid) throws GeneralSecurityException {
    String header =
        "{\"typ\":\"JWT\",\"alg\":\"RS256\""
            + (kid.isEmpty() ? "" : ",\"kid\":\"" + kid + "\"")
            + "}";
    long now = Instant.now().getEpochSecond();
    String input =
        encode(header)
            + "."
            + encode(
                "{\"iat\":"
                    + now
                    + ",\"exp\":"
                    + (now + 600)
                    + ",\"username\":\"a@exemple.test\"}");
    Signature signature = Signature.getInstance("SHA256withRSA");
    signature.initSign(FIX.keys.privateKey());
    signature.update(input.getBytes(StandardCharsets.US_ASCII));

    RawHttp.Response r =
        RawHttp.send(
            port,
            "GET",
            "/api/boards",
            "Authorization: Bearer " + input + "." + B64.encodeToString(signature.sign()));

    assertThat(r.status()).isEqualTo(200);
  }
}

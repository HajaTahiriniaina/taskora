package com.taskora.security.jwt;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Réponse 401 au format Lexik, mêmes octets et mêmes en-têtes que {@code
 * LexikAuthenticationEntryPoint} d'identity-service : {@code {"code":401,"message":…}}, {@code
 * Content-Type: application/json} sans charset, {@code Cache-Control: no-cache, private}, {@code
 * WWW-Authenticate: Bearer}.
 */
public final class LexikErrorResponse {
  private static final int STATUS = 401;

  private final byte[] body;

  private LexikErrorResponse(byte[] body) {
    this.body = body;
  }

  /**
   * Construit la réponse d'un motif de refus.
   *
   * @param error motif Lexik
   * @return la réponse 401 correspondante
   */
  public static LexikErrorResponse of(LexikError error) {
    String json = "{\"code\":" + STATUS + ",\"message\":\"" + error.message() + "\"}";
    return new LexikErrorResponse(json.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Code HTTP.
   *
   * @return 401
   */
  public int status() {
    return STATUS;
  }

  /**
   * Corps JSON, copie à chaque appel.
   *
   * @return les octets du corps
   */
  public byte[] body() {
    return body.clone();
  }

  /**
   * En-têtes de la réponse.
   *
   * @return une table non modifiable nom → valeur
   */
  public Map<String, String> headers() {
    return Map.of(
        "Content-Type", "application/json",
        "Cache-Control", "no-cache, private",
        "WWW-Authenticate", "Bearer");
  }
}

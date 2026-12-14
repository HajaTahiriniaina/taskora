package com.taskora.attachment.support;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Base des tests web de T1 : service complet sur un port aléatoire (vrais en-têtes HTTP), MariaDB
 * Testcontainers (compte {@code attachment}), clé publique JWT de {@link Jwt}, compteurs SQL et
 * enregistreur du stockage ({@link T1Instrumentation}). Chaque classe concrète déclare un seul
 * {@code @DynamicPropertySource} qui appelle {@link #configure(DynamicPropertyRegistry, Map)} avec
 * {@link #localDriver()}, {@link #s3Driver(boolean)} ou ses propres surcharges.
 */
@Import(T1Instrumentation.class)
// Un contexte par classe (propriétés distinctes) : fermé en fin de classe, sinon les réserves de
// connexions Hikari (10 par contexte) épuisent max_connections de MariaDB.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class T1WebTestBase extends AttachmentContextTestBase {
  /** URL publique de la passe « 301 » (comme le miroir : barre finale retirée par le service). */
  public static final String PUBLIC_URL = "https://cdn.exemple.test/";

  @LocalServerPort protected int port;
  @LocalManagementPort protected int managementPort;

  /** Surcharges du pilote local. */
  public static Map<String, Supplier<Object>> localDriver() {
    return new LinkedHashMap<>();
  }

  /**
   * Surcharges du pilote S3 (émulateur s3mock, préfixe {@code pfx/}).
   *
   * @param publicUrl vrai pour renseigner {@code AWS_S3_PUBLIC_URL} (301 public)
   */
  public static Map<String, Supplier<Object>> s3Driver(boolean publicUrl) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>();
    o.put("STORAGE_DRIVER", () -> "s3");
    o.put(
        "AWS_S3_BUCKET",
        () -> {
          S3Mock.bucket(T1Data.BUCKET);
          return T1Data.BUCKET;
        });
    o.put("AWS_S3_REGION", () -> S3Mock.REGION);
    o.put("AWS_S3_ENDPOINT", S3Mock::endpoint);
    o.put("AWS_S3_PREFIX", () -> "/pfx/");
    o.put("AWS_ACCESS_KEY_ID", () -> S3Mock.TEST_KEY_ID);
    o.put("AWS_SECRET_ACCESS_KEY", () -> S3Mock.TEST_SECRET);
    if (publicUrl) {
      o.put("AWS_S3_PUBLIC_URL", () -> PUBLIC_URL);
    }
    return o;
  }

  /** Enregistre la configuration du contexte (surcharges + clé publique JWT). */
  protected static void configure(
      DynamicPropertyRegistry registry, Map<String, Supplier<Object>> overrides) {
    Map<String, Supplier<Object>> all = new LinkedHashMap<>(overrides);
    all.putIfAbsent("JWT_PUBLIC_KEY_PATH", Jwt::publicKeyPath);
    registerProperties(registry, all);
  }

  @BeforeEach
  void resetInstrumentation() {
    T1Instrumentation.reset();
  }

  /** {@code GET} d'une cible brute. */
  protected RawHttp.Response get(String target, String... headers) {
    return RawHttp.send(port, "GET", target, headers);
  }

  /** {@code HEAD} d'une cible brute. */
  protected RawHttp.Response head(String target, String... headers) {
    return RawHttp.send(port, "HEAD", target, headers);
  }

  /** {@code GET} authentifié par le jeton Symfony de l'utilisateur. */
  protected RawHttp.Response getAs(int userId, String target, String... headers) {
    String[] all = new String[headers.length + 1];
    all[0] = "Authorization: Bearer " + T1Data.token(userId);
    System.arraycopy(headers, 0, all, 1, headers.length);
    return RawHttp.send(port, "GET", target, all);
  }

  /** Cible de {@code /content}. */
  protected static String content(Object id) {
    return "/api/attachments/" + id + "/content";
  }

  /** Cible de {@code /uploads}. */
  protected static String upload(String key) {
    return "/uploads/" + key;
  }
}

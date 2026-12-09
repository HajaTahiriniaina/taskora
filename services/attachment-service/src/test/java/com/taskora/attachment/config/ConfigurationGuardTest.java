package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.support.Sentinels;
import java.net.URI;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-027 (critique) — {@link ConfigurationGuard} : chaque ligne du tableau d'A-ATT-7, refus
 * (message exact, sans valeur) ou acceptation, avant toute connexion.
 */
class ConfigurationGuardTest {
  private static final long PLENTY = Long.MAX_VALUE / 2;

  private static Map<String, String> valid() {
    Map<String, String> env = new HashMap<>();
    env.put("ATTACHMENT_DB_PASSWORD", Sentinels.DB_PASSWORD);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", Sentinels.INTERNAL_SECRET);
    return env;
  }

  private static Map<String, String> s3() {
    Map<String, String> env = valid();
    env.put("STORAGE_DRIVER", "s3");
    env.put("AWS_S3_BUCKET", Sentinels.BUCKET);
    env.put("AWS_S3_REGION", "eu-west-3");
    env.put("AWS_ACCESS_KEY_ID", Sentinels.AWS_KEY_ID);
    env.put("AWS_SECRET_ACCESS_KEY", Sentinels.AWS_SECRET);
    return env;
  }

  private static AttachmentProperties accept(Map<String, String> env) {
    return ConfigurationGuard.validate(env::get, PLENTY);
  }

  private static void refuse(Map<String, String> env, String message) {
    refuse(env, PLENTY, message);
  }

  private static void refuse(Map<String, String> env, long tmp, String message) {
    assertThatThrownBy(() -> ConfigurationGuard.validate(env::get, tmp))
        .isInstanceOf(ConfigurationException.class)
        .hasMessage(message)
        .satisfies(e -> {
          for (String v : env.values()) {
            if (v != null && v.length() >= 8) {
              assertThat(e.getMessage()).as("message sans valeur").doesNotContain(v);
            }
          }
        });
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — valeurs par défaut : base, utilisateur, fuseau, pilote local, dossier,"
          + " Gotenberg, clé JWT, marqueur off, concurrence 4")
  void defaults() {
    AttachmentProperties p = accept(valid());
    assertThat(p.dbUrl()).isEqualTo("jdbc:mariadb://database:3306/taskora");
    assertThat(p.dbUser()).isEqualTo("attachment");
    assertThat(p.dbPassword()).isEqualTo(Sentinels.DB_PASSWORD);
    assertThat(p.legacyZone()).isEqualTo(ZoneId.of("Europe/Paris"));
    assertThat(p.storageDriver()).isEqualTo(AttachmentProperties.StorageDriver.LOCAL);
    assertThat(p.localDir()).isEqualTo(Path.of("/srv/uploads"));
    assertThat(p.gotenbergUrl()).isEqualTo(URI.create("http://converter:3000"));
    assertThat(p.jwtPublicKeyPath()).isEqualTo(Path.of("/run/taskora/jwt/public.pem"));
    assertThat(p.routingMarker()).isFalse();
    assertThat(p.uploadConcurrency()).isEqualTo(4);
    assertThat(p.s3Prefix()).isEmpty();
    assertThat(p.boardToAttachmentSecret()).isEqualTo(Sentinels.INTERNAL_SECRET);
  }

  @ParameterizedTest(name = "STORAGE_DRIVER=« {0} » → {1}")
  @CsvSource(
      value = {
        "s3|S3",
        "S3|S3",
        "' s3 '|S3",
        "''|LOCAL",
        "local|LOCAL",
        "minio|LOCAL",
        "gcs|LOCAL"
      },
      delimiter = '|')
  @DisplayName(
      "SC-ATTACH-027 — pilote : s3 (rogné, insensible à la casse) → S3 ; vide ou autre → local"
          + " (comme StorageFactory)")
  void driver(String raw, AttachmentProperties.StorageDriver expected) {
    Map<String, String> env = s3();
    env.put("STORAGE_DRIVER", raw);
    assertThat(accept(env).storageDriver()).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-ATTACH-027 — pilote absent → local")
  void driverAbsent() {
    assertThat(accept(valid()).storageDriver()).isEqualTo(AttachmentProperties.StorageDriver.LOCAL);
  }

  @ParameterizedTest(name = "sans {0}")
  @ValueSource(strings = {"AWS_S3_BUCKET", "AWS_S3_REGION"})
  @DisplayName(
      "SC-ATTACH-027 — STORAGE_DRIVER=s3 sans bucket ou sans région (absent ou vide) : refus, message"
          + " de Symfony repris tel quel")
  void s3RequiresBucketAndRegion(String name) {
    Map<String, String> env = s3();
    env.remove(name);
    refuse(env, "STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION.");
    env.put(name, "");
    refuse(env, "STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION.");
  }

  @Test
  @DisplayName("SC-ATTACH-027 — pilote local : bucket et région non exigés")
  void localDoesNotRequireBucket() {
    Map<String, String> env = valid();
    env.put("STORAGE_DRIVER", "local");
    env.put("ATTACHMENT_LOCAL_DIR", "/srv/autre");
    AttachmentProperties p = accept(env);
    assertThat(p.storageDriver()).isEqualTo(AttachmentProperties.StorageDriver.LOCAL);
    assertThat(p.localDir()).isEqualTo(Path.of("/srv/autre"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — identifiants AWS vides ou absents : chaîne d'identifiants par défaut, sans"
          + " erreur")
  void emptyCredentialsAccepted() {
    Map<String, String> env = s3();
    env.put("AWS_ACCESS_KEY_ID", "");
    env.put("AWS_SECRET_ACCESS_KEY", "");
    AttachmentProperties p = accept(env);
    assertThat(p.s3AccessKeyId()).isNullOrEmpty();
    assertThat(p.s3SecretAccessKey()).isNullOrEmpty();
    env.remove("AWS_ACCESS_KEY_ID");
    env.remove("AWS_SECRET_ACCESS_KEY");
    assertThat(accept(env).storageDriver()).isEqualTo(AttachmentProperties.StorageDriver.S3);
  }

  @ParameterizedTest(name = "AWS_S3_ENDPOINT=« {0} »")
  @ValueSource(
      strings = {
        "s3mock:9090",
        "/relatif",
        "ftp://s3.exemple.test",
        "http://",
        "pas une url",
        "http//x"
      })
  @DisplayName("SC-ATTACH-027 — point d'accès qui n'est pas une URL absolue http(s) : refus")
  void endpointMustBeAbsolute(String endpoint) {
    Map<String, String> env = s3();
    env.put("AWS_S3_ENDPOINT", endpoint);
    refuse(env, "AWS_S3_ENDPOINT doit être une URL absolue.");
  }

  @Test
  @DisplayName("SC-ATTACH-027 — point d'accès vide ou URL absolue : accepté")
  void endpointAccepted() {
    Map<String, String> env = s3();
    env.put("AWS_S3_ENDPOINT", "");
    assertThat(accept(env).s3Endpoint()).isNull();
    env.put("AWS_S3_ENDPOINT", "http://s3mock:9090");
    assertThat(accept(env).s3Endpoint()).isEqualTo(URI.create("http://s3mock:9090"));
    env.put("AWS_S3_ENDPOINT", "https://s3.eu-west-3.amazonaws.com");
    assertThat(accept(env).s3Endpoint())
        .isEqualTo(URI.create("https://s3.eu-west-3.amazonaws.com"));
  }

  @ParameterizedTest(name = "AWS_S3_PUBLIC_URL=« {0} »")
  @ValueSource(strings = {"cdn.exemple.test", "/static", "ftp://cdn.exemple.test", "https://"})
  @DisplayName("SC-ATTACH-027 — URL publique qui n'est pas une URL absolue : refus (DV-5)")
  void publicUrlMustBeAbsolute(String url) {
    Map<String, String> env = s3();
    env.put("AWS_S3_PUBLIC_URL", url);
    refuse(env, "AWS_S3_PUBLIC_URL doit être une URL absolue.");
  }

  @ParameterizedTest(name = "AWS_S3_PREFIX=« {0} » → « {1} »")
  @CsvSource(
      value = {
        "''|''",
        "pref|pref/",
        "/pref/|pref/",
        "pref/|pref/",
        "///|''",
        "a/b|a/b/",
        "/a/b//|a/b/"
      },
      delimiter = '|')
  @DisplayName("SC-ATTACH-027 — préfixe normalisé comme Symfony : trim('/') puis / final")
  void prefixNormalized(String raw, String expected) {
    Map<String, String> env = s3();
    env.put("AWS_S3_PREFIX", raw);
    assertThat(accept(env).s3Prefix()).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-ATTACH-027 — ATTACHMENT_DB_PASSWORD absent ou vide : refus")
  void dbPasswordRequired() {
    Map<String, String> env = valid();
    env.remove("ATTACHMENT_DB_PASSWORD");
    refuse(env, "ATTACHMENT_DB_PASSWORD est obligatoire.");
    env.put("ATTACHMENT_DB_PASSWORD", "");
    refuse(env, "ATTACHMENT_DB_PASSWORD est obligatoire.");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — secret interne vide, absent, trop court (< 32), égal au mot de passe de base"
          + " ou au secret AWS : refus")
  void internalSecret() {
    String message = "INTERNAL_SECRET_BOARD_TO_ATTACHMENT est vide, trop court ou réutilisé.";
    Map<String, String> env = s3();
    env.remove("INTERNAL_SECRET_BOARD_TO_ATTACHMENT");
    refuse(env, message);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", "");
    refuse(env, message);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", "s".repeat(31));
    refuse(env, message);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", Sentinels.DB_PASSWORD + "-suffixe-assez-long");
    env.put("ATTACHMENT_DB_PASSWORD", Sentinels.DB_PASSWORD + "-suffixe-assez-long");
    refuse(env, message);
    env.put("ATTACHMENT_DB_PASSWORD", Sentinels.DB_PASSWORD);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", Sentinels.AWS_SECRET + "-suffixe-assez-long");
    env.put("AWS_SECRET_ACCESS_KEY", Sentinels.AWS_SECRET + "-suffixe-assez-long");
    refuse(env, message);
    env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", "s".repeat(32));
    assertThat(accept(env).boardToAttachmentSecret()).hasSize(32);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "INTERNAL_API_SECRET",
        "INTERNAL_SECRET_BOARD_TO_SYMFONY",
        "INTERNAL_SECRET_IDENTITY_TO_BOARD",
        "JWT_PASSPHRASE",
        "JWT_SECRET_KEY"
      })
  @DisplayName(
      "SC-ATTACH-027 — secret interdit (U12) présent et non vide : refus « <NOM> ne doit pas être"
          + " fourni à attachment-service. » ; vide : accepté")
  void forbiddenSecrets(String name) {
    Map<String, String> env = valid();
    env.put(name, Sentinels.TOKEN);
    refuse(env, name + " ne doit pas être fourni à attachment-service.");
    env.put(name, "");
    assertThat(accept(env)).isNotNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — GOTENBERG_URL absente ou vide → http://converter:3000 ; renseignée →"
          + " conservée")
  void gotenberg() {
    Map<String, String> env = valid();
    env.put("GOTENBERG_URL", "");
    assertThat(accept(env).gotenbergUrl()).isEqualTo(URI.create("http://converter:3000"));
    env.put("GOTENBERG_URL", "http://gotenberg.exemple.test:3000");
    assertThat(accept(env).gotenbergUrl())
        .isEqualTo(URI.create("http://gotenberg.exemple.test:3000"));
  }

  @Test
  @DisplayName("SC-ATTACH-027 — ATTACHMENT_ROUTING_MARKER=on → marqueur ; autre valeur → off")
  void routingMarker() {
    Map<String, String> env = valid();
    env.put("ATTACHMENT_ROUTING_MARKER", "on");
    assertThat(accept(env).routingMarker()).isTrue();
    env.put("ATTACHMENT_ROUTING_MARKER", "off");
    assertThat(accept(env).routingMarker()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — espace temporaire : N × 2 × 105 Mo exigés ; insuffisant → refus « Espace"
          + " temporaire insuffisant pour les téléversements. »")
  void tmpSpace() {
    String message = "Espace temporaire insuffisant pour les téléversements.";
    Map<String, String> env = valid();
    env.put("ATTACHMENT_UPLOAD_CONCURRENCY", "2");
    refuse(env, 0L, message);
    refuse(env, 2L * 2 * 105 * 1000 * 1000 - 1, message);
    assertThat(
            ConfigurationGuard.validate(env::get, 2L * 2 * 105 * 1024 * 1024).uploadConcurrency())
        .isEqualTo(2);
    env.remove("ATTACHMENT_UPLOAD_CONCURRENCY");
    refuse(env, 3L * 2 * 105 * 1000 * 1000, message);
  }
}

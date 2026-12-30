package com.taskora.attachment.contract;

import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.S3Mock;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1WebTestBase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.JsonNode;

/**
 * SC-RETRAIT-015 — objets et lignes <b>écrits par Symfony</b> et réponses de Symfony
 * (contract-golden/symfony-attachment-&lt;pilote&gt;.json), rejoués contre attachment-service seul.
 */
abstract class SymfonyDataContractTestBase extends T1WebTestBase {
  private static final String BUCKET = "taskora-ci";
  private static final String PREFIX = "ci-pref/";

  static Map<String, Supplier<Object>> s3Overrides() {
    Map<String, Supplier<Object>> o = s3Driver(false);
    o.put(
        "AWS_S3_BUCKET",
        () -> {
          S3Mock.bucket(BUCKET);
          return BUCKET;
        });
    o.put("AWS_S3_PREFIX", () -> "/" + PREFIX);
    return o;
  }

  static void contractProperties(DynamicPropertyRegistry r, Map<String, Supplier<Object>> driver) {
    Map<String, Supplier<Object>> overrides = new LinkedHashMap<>(driver);
    overrides.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "4");
    configure(r, overrides);
  }

  abstract String driver();

  @Test
  void symfonyDataAndAnswersAreReproduced() throws Exception {
    JsonNode golden = Golden.read("symfony-attachment-" + driver() + ".json");
    Map<String, String> tokens = new LinkedHashMap<>();
    golden
        .get("actors")
        .properties()
        .forEach(a ->
            tokens.put(
                a.getKey(),
                Jwt.identity(
                    a.getValue().get("email").asString(), a.getValue().get("id").asInt())));
    AttachmentWorld.Store store = "s3".equals(driver()) ? s3() : local();
    for (var object : golden.get("objects").properties()) {
      JsonNode o = object.getValue();
      Map<String, String> options = new LinkedHashMap<>();
      o.get("options").properties().forEach(p -> options.put(p.getKey(), p.getValue().asString()));
      store.write(
          object.getKey(),
          Base64.getDecoder().decode(golden.get("blobs").get(o.get("blob").asString()).asString()),
          options);
    }
    try (Connection db = AttachmentDatabase.rootConnection()) {
      Golden.load(db, golden.get("dataset"));
      // Les deux pilotes partagent la base et les identifiants d'événement : sans ceci, les
      // libérations du second seraient des rejeux.
      try (var s = db.createStatement()) {
        s.execute("DELETE FROM attachment.internal_event_receipt");
      }
      Golden.assertSame(
          golden.get("observations"),
          AttachmentCorpus.run(
              new AttachmentWorld(
                  "http://localhost:" + port,
                  driver(),
                  "/uploads",
                  Sentinels.INTERNAL_SECRET,
                  tokens,
                  golden.get("ids"),
                  db,
                  store)));
    }
  }

  private static AttachmentWorld.Store local() {
    Path root = AttachmentContextTestBase.LOCAL_DIR;
    return new LocalStore(root);
  }

  private static AttachmentWorld.Store s3() {
    S3Mock.bucket(BUCKET);
    return new AttachmentWorld.Store() {
      @Override
      public boolean exists(String key) {
        try (S3Client s3 = S3Mock.client()) {
          s3.headObject(b -> b.bucket(BUCKET).key(PREFIX + key));
          return true;
        } catch (S3Exception e) {
          if (e.statusCode() == 404) {
            return false;
          }
          throw e;
        }
      }

      private ResponseBytes<GetObjectResponse> get(String key) {
        try (S3Client s3 = S3Mock.client()) {
          return s3.getObject(
              b -> b.bucket(BUCKET).key(PREFIX + key), ResponseTransformer.toBytes());
        }
      }

      @Override
      public byte[] read(String key) {
        return get(key).asByteArray();
      }

      @Override
      public Map<String, String> options(String key) {
        try (S3Client s3 = S3Mock.client()) {
          var h = s3.headObject(b -> b.bucket(BUCKET).key(PREFIX + key));
          Map<String, String> out = new java.util.TreeMap<>();
          out.put("content-type", h.contentType());
          if (h.cacheControl() != null) {
            out.put("cache-control", h.cacheControl());
          }
          if (h.serverSideEncryptionAsString() != null) {
            out.put("sse", h.serverSideEncryptionAsString());
          }
          return out;
        }
      }

      @Override
      public void write(String key, byte[] bytes, Map<String, String> options) {
        try (S3Client s3 = S3Mock.client()) {
          s3.putObject(
              b ->
                  b.bucket(BUCKET)
                      .key(PREFIX + key)
                      .contentType(options.get("content-type"))
                      .cacheControl(options.get("cache-control"))
                      .serverSideEncryption(options.get("sse")),
              RequestBody.fromBytes(bytes));
        }
      }
    };
  }

  /** Stockage local : les fichiers du dossier du service. */
  private record LocalStore(Path root) implements AttachmentWorld.Store {
    @Override
    public boolean exists(String key) {
      return Files.isRegularFile(root.resolve(key));
    }

    @Override
    public byte[] read(String key) {
      try {
        return Files.readAllBytes(root.resolve(key));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    @Override
    public Map<String, String> options(String key) {
      return Map.of();
    }

    @Override
    public void write(String key, byte[] bytes, Map<String, String> options) {
      try {
        Files.createDirectories(root.resolve(key).getParent());
        Files.write(root.resolve(key), bytes);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}

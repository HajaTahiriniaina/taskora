package com.taskora.attachment.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Contrôle du stockage des tests de T2 (dossier local ou émulateur s3mock, bucket et préfixe de
 * {@link T1Data}) : présence, octets, options d'objet, liste des clés.
 */
public final class T2Storage {
  private final String driver;

  private T2Storage(String driver) {
    this.driver = driver;
  }

  /** Pilote local. */
  public static T2Storage local() {
    return new T2Storage("local");
  }

  /** Pilote S3 (s3mock). */
  public static T2Storage s3() {
    S3Mock.bucket(T1Data.BUCKET);
    return new T2Storage("s3");
  }

  /** Pilote ({@code local} ou {@code s3}). */
  public String driver() {
    return driver;
  }

  /** Options d'un objet S3. */
  public record S3Options(
      String contentType, String cacheControl, String serverSideEncryption, long length) {}

  /** L'objet existe-t-il ? */
  public boolean exists(String key) {
    if ("local".equals(driver)) {
      return Files.isRegularFile(AttachmentContextTestBase.LOCAL_DIR.resolve(key));
    }
    try (S3Client s3 = S3Mock.client()) {
      s3.headObject(b -> b.bucket(T1Data.BUCKET).key(T1Data.PREFIX + key));
      return true;
    } catch (NoSuchKeyException e) {
      return false;
    } catch (S3Exception e) {
      if (e.statusCode() == 404) {
        return false;
      }
      throw e;
    }
  }

  /** Octets d'un objet. */
  public byte[] read(String key) {
    if ("local".equals(driver)) {
      try {
        return Files.readAllBytes(AttachmentContextTestBase.LOCAL_DIR.resolve(key));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
    try (S3Client s3 = S3Mock.client()) {
      return s3.getObject(
              b -> b.bucket(T1Data.BUCKET).key(T1Data.PREFIX + key), ResponseTransformer.toBytes())
          .asByteArray();
    }
  }

  /** Options d'un objet S3 (pilote S3 seulement). */
  public S3Options s3Options(String key) {
    HeadObjectResponse h = S3Mock.head(T1Data.BUCKET, T1Data.PREFIX + key);
    return new S3Options(
        h.contentType(), h.cacheControl(), h.serverSideEncryptionAsString(), h.contentLength());
  }

  /** Chemin d'un objet local. */
  public Path localPath(String key) {
    return AttachmentContextTestBase.LOCAL_DIR.resolve(key);
  }

  /** Toutes les clés du stockage (sans préfixe), triées. */
  public Set<String> keys() {
    Set<String> out = new TreeSet<>();
    if ("local".equals(driver)) {
      Path root = AttachmentContextTestBase.LOCAL_DIR;
      try (Stream<Path> walk = Files.walk(root)) {
        walk.filter(Files::isRegularFile)
            .forEach(p -> out.add(root.relativize(p).toString().replace('\\', '/')));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    } else {
      for (String k : S3Mock.keys(T1Data.BUCKET, T1Data.PREFIX)) {
        out.add(k.substring(T1Data.PREFIX.length()));
      }
    }
    return out;
  }

  /** Dépôt d'objets de préparation. */
  public T1Data.Store store() {
    return "local".equals(driver) ? T1Data.local() : T1Data.s3();
  }

  /** Options d'objet attendues (Symfony) pour un original ou une miniature. */
  public static Map<String, String> expectedS3Options() {
    return Map.of("cacheControl", "public, max-age=31536000, immutable", "sse", "AES256");
  }
}

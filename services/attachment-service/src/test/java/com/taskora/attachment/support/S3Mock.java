package com.taskora.attachment.support;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * Émulateur S3 des tests (A-ATT-9 point 1) : {@code adobe/s3mock} 5.2.3 épinglé par digest, dans un
 * {@code GenericContainer} (sans le module s3mock-testcontainers). Le client de contrôle ci-dessous
 * sert seulement à préparer (bucket) et à vérifier (objets présents) ; il n'est pas l'adaptateur
 * testé.
 */
public final class S3Mock {
  /**
   * {@code adobe/s3mock:5.2.3}, digest de l'index multi-architecture relevé le 08/12/2026 par
   * {@code docker buildx imagetools inspect adobe/s3mock:5.2.3}.
   */
  public static final String IMAGE =
      "adobe/s3mock@sha256:ab01a6946750f451ca215a47e91030695b260e4003b8a5a6201d25029b8fca92";

  public static final String REGION = "eu-west-3";

  /** Identifiants factices (s3mock ne contrôle pas la signature). */
  public static final String TEST_KEY_ID = "test-key-id-factice";

  public static final String TEST_SECRET = "test-secret-factice";

  private static GenericContainer<?> container;

  private S3Mock() {}

  @SuppressWarnings("resource")
  public static synchronized GenericContainer<?> container() {
    if (container == null) {
      container =
          new GenericContainer<>(DockerImageName.parse(IMAGE))
              .withExposedPorts(9090)
              .waitingFor(Wait.forHttp("/").forPort(9090).forStatusCodeMatching(s -> s < 500));
      container.start();
    }
    return container;
  }

  /** Point d'accès HTTP de l'émulateur. */
  public static String endpoint() {
    GenericContainer<?> c = container();
    return "http://" + c.getHost() + ":" + c.getMappedPort(9090);
  }

  /** Client de contrôle (adressage par chemin). */
  public static S3Client client() {
    return S3Client.builder()
        .region(Region.of(REGION))
        .endpointOverride(URI.create(endpoint()))
        .forcePathStyle(true)
        .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
        .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create(TEST_KEY_ID, TEST_SECRET)))
        .build();
  }

  /** Crée le bucket s'il n'existe pas. */
  public static void bucket(String name) {
    try (S3Client s3 = client()) {
      try {
        s3.headBucket(b -> b.bucket(name));
      } catch (software.amazon.awssdk.services.s3.model.S3Exception e) {
        s3.createBucket(b -> b.bucket(name));
      }
    }
  }

  /** Clés présentes sous un préfixe. */
  public static List<String> keys(String bucket, String prefix) {
    try (S3Client s3 = client()) {
      List<String> out = new ArrayList<>();
      for (S3Object o :
          s3.listObjectsV2Paginator(
                  ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build())
              .contents()) {
        out.add(o.key());
      }
      return out;
    }
  }

  /** En-têtes d'un objet (contrôle). */
  public static HeadObjectResponse head(String bucket, String key) {
    try (S3Client s3 = client()) {
      return s3.headObject(b -> b.bucket(bucket).key(key));
    }
  }
}

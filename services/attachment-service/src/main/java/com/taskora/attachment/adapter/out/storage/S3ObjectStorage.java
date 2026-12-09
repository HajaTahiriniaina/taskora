package com.taskora.attachment.adapter.out.storage;

import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.AsciiFallback;
import com.taskora.attachment.domain.model.ContentDisposition;
import com.taskora.attachment.domain.model.PhpString;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Error;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Stockage S3 ou compatible (A-ATT-2 point 3) : AWS SDK v2 synchrone, client {@code
 * apache5-client}, {@code S3Presigner} (60 min), préfixe {@code trim($prefix, '/').'/'}, lots de 1
 * 000.
 */
public final class S3ObjectStorage implements ObjectStoragePort, AutoCloseable {
  static final String PUT_CACHE_CONTROL = "public, max-age=31536000, immutable";
  static final String PUBLIC_CACHE_CONTROL = "public, max-age=86400";
  static final String PRESIGNED_CACHE_CONTROL = "private, max-age=600";
  static final Duration PRESIGN_TTL = Duration.ofMinutes(60);
  static final int BATCH = 1000;
  private static final String DEFAULT_TYPE = "application/octet-stream";

  private final String bucket;
  private final String prefix;
  private final @Nullable String publicUrl;
  private final Slugger slugger;
  private final S3Client client;
  private final S3Presigner presigner;

  /**
   * Construit les clients S3 (région, identifiants statiques seulement si les deux sont non vides,
   * point d'accès et adressage par chemin, sommes de contrôle {@code WHEN_REQUIRED}).
   *
   * @param settings réglages
   * @param slugger translittération du nom de repli
   */
  public S3ObjectStorage(S3StorageSettings settings, Slugger slugger) {
    this.bucket = settings.bucket();
    String trimmed = PhpString.trim(nullToEmpty(settings.prefix()), "/");
    this.prefix = trimmed.isEmpty() ? "" : trimmed + "/";
    String pub = nullToEmpty(settings.publicUrl());
    this.publicUrl = pub.isEmpty() ? null : PhpString.rtrim(pub, "/");
    this.slugger = slugger;

    Region region = Region.of(settings.region());
    AwsCredentialsProvider credentials = credentials(settings);
    String endpoint = nullToEmpty(settings.endpoint());
    S3Configuration serviceConfig =
        S3Configuration.builder()
            .pathStyleAccessEnabled(!endpoint.isEmpty())
            .chunkedEncodingEnabled(false)
            .build();

    S3ClientBuilder builder =
        S3Client.builder()
            .region(region)
            .credentialsProvider(credentials)
            .serviceConfiguration(serviceConfig)
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .httpClientBuilder(
                Apache5HttpClient.builder()
                    .connectionTimeout(settings.connectTimeout())
                    .socketTimeout(settings.socketTimeout()))
            .overrideConfiguration(c -> c.apiCallAttemptTimeout(settings.apiCallAttemptTimeout()));
    S3Presigner.Builder presignerBuilder =
        S3Presigner.builder()
            .region(region)
            .credentialsProvider(credentials)
            .serviceConfiguration(serviceConfig);
    if (!endpoint.isEmpty()) {
      URI uri = URI.create(endpoint);
      builder.endpointOverride(uri);
      presignerBuilder.endpointOverride(uri);
    }
    this.client = builder.build();
    this.presigner = presignerBuilder.build();
  }

  private static AwsCredentialsProvider credentials(S3StorageSettings settings) {
    String id = nullToEmpty(settings.accessKeyId());
    String secret = nullToEmpty(settings.secretAccessKey());
    if (!id.isEmpty() && !secret.isEmpty()) {
      return StaticCredentialsProvider.create(AwsBasicCredentials.create(id, secret));
    }
    return DefaultCredentialsProvider.builder().build();
  }

  private static String nullToEmpty(@Nullable String value) {
    return value == null ? "" : value;
  }

  private String objectKey(StorageKey key) {
    return prefix + key.value();
  }

  @Override
  public void put(StorageKey key, Path source, String contentType) {
    try {
      client.putObject(
          r ->
              r.bucket(bucket)
                  .key(objectKey(key))
                  .contentType(contentType)
                  .cacheControl(PUT_CACHE_CONTROL)
                  .serverSideEncryption(ServerSideEncryption.AES256),
          RequestBody.fromFile(source));
    } catch (SdkException e) {
      throw unavailable("put", 1, e);
    }
  }

  @Override
  public boolean exists(StorageKey key) {
    return head("exists", key).isPresent();
  }

  @Override
  public Optional<ObjectInfo> info(StorageKey key) {
    return head("info", key)
        .map(h -> {
          Long length = h.contentLength();
          String type = h.contentType();
          return new ObjectInfo(
              length == null ? 0L : length, type == null || type.isEmpty() ? DEFAULT_TYPE : type);
        });
  }

  private Optional<HeadObjectResponse> head(String operation, StorageKey key) {
    try {
      return Optional.of(client.headObject(r -> r.bucket(bucket).key(objectKey(key))));
    } catch (AwsServiceException e) {
      if (e.statusCode() == 404) {
        return Optional.empty();
      }
      throw unavailable(operation, 1, e);
    } catch (SdkException e) {
      throw unavailable(operation, 1, e);
    }
  }

  @Override
  public void delete(StorageKey key) {
    try {
      client.deleteObject(r -> r.bucket(bucket).key(objectKey(key)));
    } catch (AwsServiceException e) {
      if (e.statusCode() == 404) {
        return;
      }
      throw unavailable("delete", 1, e);
    } catch (SdkException e) {
      throw unavailable("delete", 1, e);
    }
  }

  @Override
  public void deleteMany(Collection<StorageKey> keys) {
    List<ObjectIdentifier> all = new ArrayList<>();
    for (StorageKey key : new LinkedHashSet<>(keys)) {
      all.add(ObjectIdentifier.builder().key(objectKey(key)).build());
    }
    int errors = 0;
    @Nullable String firstCode = null;
    for (int from = 0; from < all.size(); from += BATCH) {
      List<ObjectIdentifier> batch = all.subList(from, Math.min(all.size(), from + BATCH));
      DeleteObjectsResponse response;
      try {
        response =
            client.deleteObjects(
                r -> r.bucket(bucket).delete(Delete.builder().objects(batch).quiet(true).build()));
      } catch (SdkException e) {
        throw unavailable("deleteMany", batch.size(), e);
      }
      if (response.hasErrors()) {
        for (S3Error error : response.errors()) {
          errors++;
          if (firstCode == null) {
            String code = error.code();
            firstCode = code == null || code.isEmpty() ? "Unknown" : code;
          }
        }
      }
    }
    if (errors > 0) {
      throw new StorageUnavailableException(
          "deleteMany", errors, firstCode == null ? "Unknown" : firstCode, null);
    }
  }

  @Override
  public void download(StorageKey key, Path target) {
    try (InputStream in = get("download", key)) {
      Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new StorageUnavailableException("download", 1, e.getClass().getSimpleName(), e);
    }
  }

  @Override
  public InputStream openStream(StorageKey key) {
    return get("openStream", key);
  }

  private ResponseInputStream<GetObjectResponse> get(String operation, StorageKey key) {
    try {
      return client.getObject(
          GetObjectRequest.builder().bucket(bucket).key(objectKey(key)).build());
    } catch (AwsServiceException e) {
      if (e.statusCode() == 404) {
        throw new ObjectNotFoundException();
      }
      throw unavailable(operation, 1, e);
    } catch (SdkException e) {
      throw unavailable(operation, 1, e);
    }
  }

  @Override
  public Delivery deliveryFor(StorageKey key, String filename, boolean inline, String contentType) {
    String base = publicUrl;
    if (inline && base != null) {
      return new Delivery.Redirect(
          301, URI.create(base + "/" + objectKey(key)), PUBLIC_CACHE_CONTROL);
    }
    String disposition =
        ContentDisposition.make(
            inline ? "inline" : "attachment", filename, AsciiFallback.of(filename, slugger));
    try {
      URI location =
          presigner
              .presignGetObject(p ->
                  p.signatureDuration(PRESIGN_TTL)
                      .getObjectRequest(r ->
                          r.bucket(bucket)
                              .key(objectKey(key))
                              .responseContentDisposition(disposition)
                              .responseContentType(contentType)))
              .url()
              .toURI();
      return new Delivery.Redirect(302, location, PRESIGNED_CACHE_CONTROL);
    } catch (URISyntaxException e) {
      throw new StorageUnavailableException("deliveryFor", 1, "InvalidUrl", e);
    } catch (SdkException e) {
      throw unavailable("deliveryFor", 1, e);
    }
  }

  @Override
  public String describe() {
    return "s3://" + bucket + "/" + prefix;
  }

  @Override
  public void close() {
    client.close();
    presigner.close();
  }

  /** Erreur du SDK : code AWS, sinon {@code HTTP_<statut>}, sinon classe ; jamais de clé. */
  private static StorageUnavailableException unavailable(
      String operation, int count, SdkException e) {
    return new StorageUnavailableException(operation, count, errorCode(e), e);
  }

  private static String errorCode(SdkException e) {
    if (e instanceof AwsServiceException service) {
      AwsErrorDetails details = service.awsErrorDetails();
      String code = details == null ? null : details.errorCode();
      if (code != null && !code.isEmpty() && !code.contains(" ")) {
        return code;
      }
      return "HTTP_" + service.statusCode();
    }
    return e.getClass().getSimpleName();
  }
}

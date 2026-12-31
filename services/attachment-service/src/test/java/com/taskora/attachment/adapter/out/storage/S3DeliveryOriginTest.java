package com.taskora.attachment.adapter.out.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.domain.model.StorageKey;
import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/**
 * SC-PROD-205 — origine des redirections vers S3. La CSP écrite par web au démarrage doit autoriser
 * ces mêmes origines (cadre PDF, vidéo, audio) : le fichier de cas est partagé avec {@code
 * .github/scripts/entetes-stockage-compose-check.sh}. Aucun accès réseau : la signature est locale.
 */
class S3DeliveryOriginTest {
  private static final StorageKey KEY =
      StorageKey.of("2026/12/0123456789abcdef0123456789abcdef/essai.pdf");

  @ParameterizedTest(name = "bucket {0}, région {1}, point d''accès {2}, URL publique {3}")
  @CsvFileSource(resources = "/storage-origins.csv", delimiter = ';', emptyValue = "")
  @DisplayName("SC-PROD-205 origine de la redirection présignée et de la redirection publique")
  void origins(
      String bucket,
      String region,
      String endpoint,
      String publicUrl,
      String presignedOrigin,
      String publicOrigin) {
    S3StorageSettings settings =
        S3StorageSettings.of(bucket, region, "factice", "factice", endpoint, null, publicUrl);
    try (S3ObjectStorage storage = new S3ObjectStorage(settings, new IcuAsciiSlugger())) {
      assertThat(origin(storage, false)).isEqualTo(presignedOrigin);
      assertThat(origin(storage, true))
          .isEqualTo(publicOrigin == null ? presignedOrigin : publicOrigin);
    }
  }

  private static String origin(S3ObjectStorage storage, boolean inline) {
    Delivery delivery = storage.deliveryFor(KEY, "essai.pdf", inline, "application/pdf");
    URI location = ((Delivery.Redirect) delivery).location();
    return location.getScheme() + "://" + location.getRawAuthority();
  }
}

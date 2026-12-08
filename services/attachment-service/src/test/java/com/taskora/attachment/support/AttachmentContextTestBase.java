package com.taskora.attachment.support;

import com.taskora.attachment.config.AttachmentServiceApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * attachment-service complet (Flyway compris) sur un port aléatoire, gestion sur un autre port
 * aléatoire, connecté à MariaDB ({@link AttachmentDatabase}) sous le compte {@code attachment}.
 * Configuration par les noms d'A-ATT-7 ; pilote local dans un dossier temporaire ; valeurs
 * sentinelles ({@link Sentinels}) pour les secrets.
 */
@SpringBootTest(
    classes = AttachmentServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AttachmentContextTestBase {
  protected static final Path LOCAL_DIR = tempDir();

  private static Path tempDir() {
    try {
      return Files.createTempDirectory("att-local-");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void attachmentProperties(DynamicPropertyRegistry r) {
    AttachmentDatabase.register(r);
    r.add("management.server.port", () -> "0");
    r.add("STORAGE_DRIVER", () -> "local");
    r.add("ATTACHMENT_LOCAL_DIR", LOCAL_DIR::toString);
    r.add("LEGACY_ZONE", () -> "Europe/Paris");
    r.add("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", () -> Sentinels.INTERNAL_SECRET);
    r.add("ATTACHMENT_ROUTING_MARKER", () -> "off");
    r.add("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "1");
    r.add("AWS_ACCESS_KEY_ID", () -> Sentinels.AWS_KEY_ID);
    r.add("AWS_SECRET_ACCESS_KEY", () -> Sentinels.AWS_SECRET);
  }
}

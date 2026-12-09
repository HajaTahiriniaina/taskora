package com.taskora.attachment.support;

import com.taskora.attachment.config.AttachmentServiceApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * attachment-service complet (Flyway compris) sur un port aléatoire, gestion sur un autre port
 * aléatoire, connecté à MariaDB ({@link AttachmentDatabase}) sous le compte {@code attachment}.
 * Configuration par les noms d'A-ATT-7 ; pilote local dans un dossier temporaire ; valeurs
 * sentinelles ({@link Sentinels}) pour les secrets.
 *
 * <p>La classe de base ne porte pas de {@code @DynamicPropertySource} : chaque sous-classe en
 * déclare exactement un, qui appelle {@link #registerProperties(DynamicPropertyRegistry, Map)} avec
 * ses surcharges. Les valeurs par défaut et les surcharges sont fusionnées dans un registre unique
 * (la surcharge l'emporte) et chaque nom n'est enregistré qu'une fois : la valeur obtenue ne dépend
 * plus de l'ordre dans lequel Spring appelle les méthodes de la hiérarchie.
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

  /**
   * Enregistre la configuration du contexte : valeurs par défaut ci-dessous, remplacées nom par nom
   * par {@code overrides}.
   */
  protected static void registerProperties(
      DynamicPropertyRegistry r, Map<String, Supplier<Object>> overrides) {
    AttachmentDatabase.register(r);
    Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    values.put("management.server.port", () -> "0");
    values.put("STORAGE_DRIVER", () -> "local");
    values.put("ATTACHMENT_LOCAL_DIR", LOCAL_DIR::toString);
    values.put("LEGACY_ZONE", () -> "Europe/Paris");
    values.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", () -> Sentinels.INTERNAL_SECRET);
    values.put("ATTACHMENT_ROUTING_MARKER", () -> "off");
    values.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "1");
    values.put("AWS_ACCESS_KEY_ID", () -> Sentinels.AWS_KEY_ID);
    values.put("AWS_SECRET_ACCESS_KEY", () -> Sentinels.AWS_SECRET);
    values.putAll(overrides);
    values.forEach(r::add);
  }
}

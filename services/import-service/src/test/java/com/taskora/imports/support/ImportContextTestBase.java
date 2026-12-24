package com.taskora.imports.support;

import com.taskora.imports.config.ImportServiceApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * import-service complet (Flyway compris) sur des ports aléatoires, connecté à MariaDB ({@link
 * ImportDatabase}) sous le compte {@code import}. Configuration par les noms d'I-ADR-6.
 *
 * <p>Chaque sous-classe déclare exactement un {@code @DynamicPropertySource}, qui appelle {@link
 * #registerProperties(DynamicPropertyRegistry, Map)}.
 */
@SpringBootTest(
    classes = ImportServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class ImportContextTestBase {

  protected static void registerProperties(
      DynamicPropertyRegistry r, Map<String, Supplier<Object>> overrides) {
    ImportDatabase.register(r);
    Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    values.put("management.server.port", () -> "0");
    values.put("LEGACY_ZONE", () -> "Europe/Paris");
    values.put("INTERNAL_SECRET_IMPORT_TO_BOARD", () -> Sentinels.SECRET_TO_BOARD);
    values.put("INTERNAL_SECRET_IMPORT_TO_ATTACHMENT", () -> Sentinels.SECRET_TO_ATTACHMENT);
    values.put("BOARD_INTERNAL_URL", () -> "http://localhost:9");
    values.put("ATTACHMENT_INTERNAL_URL", () -> "http://localhost:9");
    values.put("IMPORT_ROUTING_MARKER", () -> "off");
    values.put("JWT_PUBLIC_KEY_PATH", Jwt::publicKeyPath);
    values.putAll(overrides);
    values.forEach(r::add);
  }
}

package com.taskora.notification.support;

import com.taskora.notification.config.NotificationServiceApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * notification-service complet (Flyway compris) sur des ports aléatoires, connecté à MariaDB
 * ({@link NotificationDatabase}) sous le compte {@code notification}. Configuration par les noms de
 * N-ADR-7, clés VAPID générées pour le test.
 *
 * <p>Chaque sous-classe déclare exactement un {@code @DynamicPropertySource}, qui appelle {@link
 * #registerProperties(DynamicPropertyRegistry, Map)}.
 */
@SpringBootTest(
    classes = NotificationServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class NotificationContextTestBase {

  protected static void registerProperties(
      DynamicPropertyRegistry r, Map<String, Supplier<Object>> overrides) {
    NotificationDatabase.register(r);
    Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    values.put("management.server.port", () -> "0");
    values.put("LEGACY_ZONE", () -> "Europe/Paris");
    values.put("VAPID_PUBLIC_KEY", () -> Sentinels.VAPID.publicKey());
    values.put("VAPID_PRIVATE_KEY", () -> Sentinels.VAPID.privateKey());
    values.put("VAPID_SUBJECT", () -> Sentinels.SUBJECT);
    values.put("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", () -> Sentinels.INTERNAL_SECRET);
    values.put("NOTIFICATION_ROUTING_MARKER", () -> "off");
    values.putAll(overrides);
    values.forEach(r::add);
  }
}

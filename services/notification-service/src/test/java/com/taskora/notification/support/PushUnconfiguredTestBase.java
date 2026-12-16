package com.taskora.notification.support;

import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** T2 sans clés VAPID (les deux variables vides). */
public abstract class PushUnconfiguredTestBase extends PushWebTestBase {
  @DynamicPropertySource
  static void unconfiguredProperties(DynamicPropertyRegistry r) {
    registerWeb(r, Map.of("VAPID_PUBLIC_KEY", () -> "", "VAPID_PRIVATE_KEY", () -> ""));
  }
}

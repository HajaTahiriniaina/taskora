package com.taskora.notification.support;

import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** T2 avec la paire VAPID de test de {@link Sentinels}. */
public abstract class PushConfiguredTestBase extends PushWebTestBase {
  @DynamicPropertySource
  static void configuredProperties(DynamicPropertyRegistry r) {
    registerWeb(r, Map.of());
  }
}

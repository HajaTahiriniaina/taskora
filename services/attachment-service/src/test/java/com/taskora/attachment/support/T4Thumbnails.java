package com.taskora.attachment.support;

import com.taskora.attachment.adapter.out.image.WebpThumbnailGenerator;
import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Générateur de miniatures retenu par un signal (décodeur lent, sans pause) : délègue au vrai
 * générateur WebP. {@code @Primary} : remplace le port dans le contexte de test.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T4Thumbnails {
  private static final AtomicInteger CALLS = new AtomicInteger();
  private static volatile Semaphore gate;
  private static volatile Runnable probe = () -> {};
  private static volatile boolean empty;

  public static void reset() {
    release(1000);
    gate = null;
    probe = () -> {};
    empty = false;
    CALLS.set(0);
  }

  public static int calls() {
    return CALLS.get();
  }

  public static void hold() {
    gate = new Semaphore(0, true);
  }

  public static void release(int n) {
    Semaphore g = gate;
    if (g != null) {
      g.release(n);
    }
  }

  public static void probe(Runnable action) {
    probe = action;
  }

  /** Le décodage échoue (aucun fichier produit). */
  public static void failing(boolean value) {
    empty = value;
  }

  @Bean
  @Primary
  ThumbnailGeneratorPort gatedThumbnailGenerator() {
    ThumbnailGeneratorPort real = new WebpThumbnailGenerator();
    return (Path source, ThumbnailPlan plan) -> {
      CALLS.incrementAndGet();
      probe.run();
      Semaphore g = gate;
      try {
        if (g != null && !g.tryAcquire(60, TimeUnit.SECONDS)) {
          throw new IllegalStateException("appel retenu jamais libéré");
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
      return empty ? Optional.<Path>empty() : real.generate(source, plan);
    };
  }
}

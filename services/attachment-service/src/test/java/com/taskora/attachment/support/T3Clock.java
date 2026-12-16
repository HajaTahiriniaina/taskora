package com.taskora.attachment.support;

import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Horloge réglable des tests de T3 : remplace le bean {@link LegacyClock} par une horloge de Paris
 * posée sur l'instant de {@link #set(Instant)} (heure réelle après {@link #reset()}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class T3Clock {
  private static volatile Instant fixed;

  /** Fige l'horloge. */
  public static void set(Instant instant) {
    fixed = instant;
  }

  /** Revient à l'heure réelle. */
  public static void reset() {
    fixed = null;
  }

  private static final class Settable extends Clock {
    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      Instant i = fixed;
      return i == null ? Instant.now() : i;
    }
  }

  @Bean
  static BeanPostProcessor t3LegacyClock() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        return bean instanceof LegacyClock
            ? new LegacyClock(new Settable(), ZoneId.of("Europe/Paris"))
            : bean;
      }
    };
  }
}

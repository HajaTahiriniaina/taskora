package com.taskora.notification.support;

import com.taskora.notification.application.port.out.PushGatewayPort;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Beans de test de T2 : service push simulé de {@link PushServiceSimulator} (résolveur insensible à
 * la casse de l'hôte, pour EN11, et même {@code SSLContext}), horloge injectée que le test peut
 * figer, et point d'accroche autour du port {@link PushGatewayPort} (SC-NOTIF-031 : agir entre la
 * lecture de l'abonnement et le rapport d'envoi).
 */
@TestConfiguration
public class PushT2TestConfig {
  private static final AtomicReference<Instant> FROZEN = new AtomicReference<>();
  private static final AtomicReference<Runnable> BEFORE_SEND = new AtomicReference<>();

  /** Fige l'horloge du contexte ; {@code null} la remet à l'heure du système. */
  public static void freezeAt(Instant instant) {
    FROZEN.set(instant);
  }

  /** Action exécutée juste avant le prochain appel de {@link PushGatewayPort#send}. */
  public static void beforeNextSend(Runnable action) {
    BEFORE_SEND.set(action);
  }

  public static void reset() {
    FROZEN.set(null);
    BEFORE_SEND.set(null);
  }

  private static final class SettableClock extends Clock {
    private final ZoneId zone;

    SettableClock(ZoneId zone) {
      this.zone = zone;
    }

    @Override
    public ZoneId getZone() {
      return zone;
    }

    @Override
    public Clock withZone(ZoneId other) {
      return new SettableClock(other);
    }

    @Override
    public Instant instant() {
      Instant frozen = FROZEN.get();
      return frozen == null ? Clock.systemUTC().instant() : frozen;
    }
  }

  private static final class CaseInsensitiveResolver implements DnsResolver {
    private final DnsResolver delegate = new PushServiceSimulator.Resolver();

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      return delegate.resolve(host.toLowerCase(Locale.ROOT));
    }

    @Override
    public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
      return delegate.resolve(host.toLowerCase(Locale.ROOT), port);
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      return host;
    }
  }

  @Bean
  @Primary
  DnsResolver t2PushDnsResolver() {
    return new CaseInsensitiveResolver();
  }

  @Bean
  @Primary
  SSLContext t2PushSslContext() {
    return new PushServiceSimulator.Beans().testPushSslContext();
  }

  @Bean
  @Primary
  Clock t2Clock() {
    return new SettableClock(ZoneOffset.UTC);
  }

  @Bean
  static BeanPostProcessor t2GatewayHook() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof PushGatewayPort gateway) {
          return (PushGatewayPort)
              (target, payload, ttl, urgency) -> {
                Runnable action = BEFORE_SEND.getAndSet(null);
                if (action != null) {
                  action.run();
                }
                return gateway.send(target, payload, ttl, urgency);
              };
        }
        return bean;
      }
    };
  }
}

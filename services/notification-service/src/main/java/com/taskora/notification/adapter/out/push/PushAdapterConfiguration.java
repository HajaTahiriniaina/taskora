package com.taskora.notification.adapter.out.push;

import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Assemblage de l'envoi push, ici parce qu'Apache HttpClient est confiné à ce paquet. Aucune
 * propriété ne change le résolveur ni la confiance TLS (N-ADR-5) : seuls des beans de test les
 * remplacent.
 */
@Configuration(proxyBeanMethods = false)
public class PushAdapterConfiguration {

  @Bean
  DnsResolver pushDnsResolver() {
    return new PublicAddressDnsResolver(SystemDefaultDnsResolver.INSTANCE);
  }

  @Bean
  SSLContext pushSslContext() throws NoSuchAlgorithmException {
    return SSLContext.getDefault();
  }

  @Bean
  HttpPushGateway httpPushGateway(
      DnsResolver dnsResolver,
      SSLContext sslContext,
      Clock clock,
      ObjectProvider<VapidJwtSigner> signer) {
    return new HttpPushGateway(
        dnsResolver,
        sslContext,
        clock,
        new Aes128GcmEncryptor(new SecureRandom()),
        signer.getIfAvailable());
  }
}

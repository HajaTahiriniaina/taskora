package com.taskora.imports.adapter.out.trello;

import java.security.NoSuchAlgorithmException;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Assemblage du client Trello, ici parce qu'Apache HttpClient est confiné à ce paquet. Aucune
 * propriété ne change le résolveur ni la confiance TLS : seuls des beans de test les remplacent.
 */
@Configuration(proxyBeanMethods = false)
public class TrelloAdapterConfiguration {

  @Bean
  DnsResolver trelloDnsResolver() {
    return new TrelloHostResolver(SystemDefaultDnsResolver.INSTANCE);
  }

  @Bean
  SSLContext trelloSslContext() throws NoSuchAlgorithmException {
    return SSLContext.getDefault();
  }

  @Bean
  HttpTrelloClient trelloClient(DnsResolver dnsResolver, SSLContext sslContext) {
    return new HttpTrelloClient(dnsResolver, sslContext);
  }
}

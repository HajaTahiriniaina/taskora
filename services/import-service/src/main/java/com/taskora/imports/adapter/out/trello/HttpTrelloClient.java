package com.taskora.imports.adapter.out.trello;

import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import java.io.OutputStream;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;

/** Client Trello sur Apache HttpClient 5 classique (I-ADR-4). Squelette. */
public class HttpTrelloClient implements TrelloClientPort {
  /**
   * Crée le client (échéance de {@code check} : 20 s).
   *
   * @param dnsResolver seule source d'adresses
   * @param sslContext contexte TLS
   */
  public HttpTrelloClient(DnsResolver dnsResolver, SSLContext sslContext) {
    this(dnsResolver, sslContext, Duration.ofSeconds(20));
  }

  /**
   * Crée le client avec une échéance de {@code check} donnée (réglage des tests).
   *
   * @param dnsResolver seule source d'adresses
   * @param sslContext contexte TLS
   * @param checkDeadline échéance totale de {@code check}
   */
  public HttpTrelloClient(
      DnsResolver dnsResolver, SSLContext sslContext, Duration checkDeadline) {}

  @Override
  public TrelloResult check(TrelloCredentials credentials) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public TrelloResult download(
      TrelloCredentials credentials, String url, OutputStream sink, Duration deadline) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}

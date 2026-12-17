package com.taskora.imports.adapter.out.trello;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/** Résolveur qui ne rend que des adresses publiques (I-ADR-4 point 2). */
public class TrelloHostResolver implements DnsResolver {
  /**
   * Crée le résolveur.
   *
   * @param system résolveur système (simulé dans les tests)
   */
  public TrelloHostResolver(DnsResolver system) {}

  @Override
  public InetAddress[] resolve(String host) throws UnknownHostException {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public String resolveCanonicalHostname(String host) throws UnknownHostException {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}

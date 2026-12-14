package com.taskora.notification.adapter.out.push;

import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.time.Duration;

/**
 * Adaptateur Apache HttpClient 5 (N-ADR-3). Le constructeur est au choix de BackCodeur : il reçoit
 * les beans {@code org.apache.hc.client5.http.DnsResolver} et {@code javax.net.ssl.SSLContext} du
 * contexte (les tests en fournissent des {@code @Primary}) et résout par {@code resolve(hôte,
 * port)}.
 */
public final class HttpPushGateway implements PushGatewayPort {

  @Override
  public PushResult send(PushTarget target, byte[] payloadJson, Duration ttl, Urgency urgency) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}

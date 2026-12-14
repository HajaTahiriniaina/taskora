package com.taskora.notification.adapter.out.push;

import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.domain.model.EndpointAllowlist;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushResult.FailureKind;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http2.HttpVersionPolicy;
import org.apache.hc.core5.io.Closer;
import org.apache.hc.core5.util.Timeout;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adaptateur Apache HttpClient 5 (N-ADR-3). Le résolveur DNS et le {@code SSLContext} viennent du
 * contexte ; la résolution se fait par {@code resolve(hôte, port)} et la connexion vise les
 * adresses rendues (N-ADR-5).
 *
 * <p>Les journaux ne portent que le code HTTP ou la cause, l'hôte et l'id de l'abonnement
 * (SC-NOTIF-017) : jamais l'endpoint, les clés, le JWT, le texte ni le message d'une exception.
 */
public final class HttpPushGateway implements PushGatewayPort, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(HttpPushGateway.class);
  private static final Timeout CONNECT_TIMEOUT = Timeout.ofSeconds(4);
  private static final Timeout TOTAL_TIMEOUT = Timeout.ofSeconds(8);
  private static final int MAX_CONCURRENT_SENDS = 8;
  private static final int MAX_CONNECTIONS = 20;
  private static final int MAX_CONNECTIONS_PER_HOST = 4;
  private static final long MAX_RETRY_AFTER_SECONDS = 86_400;
  private static final Pattern DELTA_SECONDS = Pattern.compile("[0-9]+");

  private final CloseableHttpClient client;
  private final ScheduledThreadPoolExecutor deadlines;
  private final Semaphore permits = new Semaphore(MAX_CONCURRENT_SENDS);
  private final Aes128GcmEncryptor encryptor;
  private final @Nullable VapidJwtSigner signer;
  private final Clock clock;

  /**
   * Crée l'adaptateur.
   *
   * @param dnsResolver résolveur filtrant les adresses non publiques
   * @param sslContext confiance TLS
   * @param clock horloge des {@code Retry-After} datés
   * @param encryptor chiffrement de la charge utile
   * @param signer signature VAPID, nul si le Web Push n'est pas configuré
   */
  public HttpPushGateway(
      DnsResolver dnsResolver,
      SSLContext sslContext,
      Clock clock,
      Aes128GcmEncryptor encryptor,
      @Nullable VapidJwtSigner signer) {
    this.clock = clock;
    this.encryptor = encryptor;
    this.signer = signer;
    // Ni propriétés système (aucun mandataire), ni redirection, ni nouvel essai.
    this.client =
        HttpClients.custom()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(dnsResolver)
                    .setTlsSocketStrategy(
                        ClientTlsStrategyBuilder.create().setSslContext(sslContext).buildClassic())
                    .setDefaultTlsConfig(
                        TlsConfig.custom()
                            .setHandshakeTimeout(CONNECT_TIMEOUT)
                            .setVersionPolicy(HttpVersionPolicy.FORCE_HTTP_1)
                            .build())
                    .setDefaultConnectionConfig(
                        ConnectionConfig.custom()
                            .setConnectTimeout(CONNECT_TIMEOUT)
                            .setSocketTimeout(TOTAL_TIMEOUT)
                            .setValidateAfterInactivity(Timeout.ofSeconds(1))
                            .setTimeToLive(Timeout.ofMinutes(1))
                            .build())
                    .setMaxConnTotal(MAX_CONNECTIONS)
                    .setMaxConnPerRoute(MAX_CONNECTIONS_PER_HOST)
                    .build())
            .setDefaultRequestConfig(
                RequestConfig.custom()
                    .setResponseTimeout(TOTAL_TIMEOUT)
                    .setConnectionRequestTimeout(TOTAL_TIMEOUT)
                    .build())
            .disableRedirectHandling()
            .disableAutomaticRetries()
            .disableCookieManagement()
            .disableAuthCaching()
            .disableContentCompression()
            .build();
    this.deadlines =
        new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("push-deadline").factory());
    this.deadlines.setRemoveOnCancelPolicy(true);
  }

  @Override
  public PushResult send(PushTarget target, byte[] payloadJson, Duration ttl, Urgency urgency) {
    // Recontrôle à chaque envoi, avant toute résolution (N-ADR-5 point 2).
    VapidJwtSigner vapid = signer;
    if (!EndpointAllowlist.isAllowed(target.endpoint()) || vapid == null) {
      LOG.warn("push en échec kind={} subscription={}", FailureKind.NOT_ALLOWED, target.id());
      return new PushResult.Failure(FailureKind.NOT_ALLOWED);
    }
    URI uri = URI.create(target.endpoint());
    String host = String.valueOf(uri.getHost());
    byte[] body;
    try {
      body = encryptor.encrypt(payloadJson, target.p256dh(), target.auth());
    } catch (IllegalArgumentException e) {
      return failure(FailureKind.INVALID_SUBSCRIPTION, host, target.id());
    }
    HttpPost request = new HttpPost(uri);
    request.setHeader("TTL", Long.toString(ttl.toSeconds()));
    request.setHeader("Urgency", urgency.headerValue());
    request.setHeader("Authorization", vapid.authorization(target.endpoint()));
    request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_OCTET_STREAM, "aes128gcm"));

    try {
      permits.acquire();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return failure(FailureKind.IO, host, target.id());
    }
    try {
      return execute(request, host, target.id());
    } finally {
      permits.release();
    }
  }

  private PushResult execute(HttpPost request, String host, long subscription) {
    AtomicBoolean expired = new AtomicBoolean();
    // Délai total de la requête, en plus des délais de socket (comme Guzzle « timeout 8 »).
    ScheduledFuture<?> deadline =
        deadlines.schedule(
            () -> {
              expired.set(true);
              request.cancel();
            },
            TOTAL_TIMEOUT.toMilliseconds(),
            TimeUnit.MILLISECONDS);
    try {
      ClassicHttpResponse response =
          client.executeOpen(new HttpHost("https", host), request, HttpClientContext.create());
      int status = response.getCode();
      Optional<Duration> retryAfter = retryAfter(status, response);
      HttpEntity entity = response.getEntity();
      if (entity != null && entity.getContentLength() != 0) {
        // Corps jamais lu : la connexion est abandonnée au lieu d'être vidée.
        request.cancel();
      }
      Closer.closeQuietly(response);
      return result(status, retryAfter, host, subscription);
    } catch (IOException e) {
      return failure(kind(e, expired.get()), host, subscription);
    } finally {
      deadline.cancel(false);
    }
  }

  private static PushResult result(
      int status, Optional<Duration> retryAfter, String host, long subscription) {
    if (status >= 200 && status < 300) {
      return new PushResult.Delivered();
    }
    if (status == 404 || status == 410) {
      LOG.info("push expiré status={} host={} subscription={}", status, host, subscription);
      return new PushResult.Expired(status);
    }
    LOG.warn("push refusé status={} host={} subscription={}", status, host, subscription);
    return new PushResult.Refused(status, retryAfter);
  }

  private static PushResult failure(FailureKind kind, String host, long subscription) {
    LOG.warn("push en échec kind={} host={} subscription={}", kind, host, subscription);
    return new PushResult.Failure(kind);
  }

  private static FailureKind kind(IOException e, boolean expired) {
    if (e instanceof PublicAddressDnsResolver.BlockedAddressException) {
      return FailureKind.BLOCKED_ADDRESS;
    }
    if (expired) {
      return FailureKind.TIMEOUT;
    }
    // Le délai de connexion est un SocketTimeoutException : à tester avant lui.
    if (e instanceof org.apache.hc.client5.http.ConnectTimeoutException
        || e instanceof ConnectException
        || e instanceof NoRouteToHostException
        || e instanceof UnknownHostException) {
      return FailureKind.CONNECT;
    }
    if (e instanceof SocketTimeoutException || e instanceof InterruptedIOException) {
      return FailureKind.TIMEOUT;
    }
    if (e instanceof SSLHandshakeException || e instanceof SSLPeerUnverifiedException) {
      return FailureKind.TLS;
    }
    return FailureKind.IO;
  }

  /** {@code Retry-After} des seules réponses 429 et 503 (N-ADR-3 point 5), borné à 24 h. */
  private Optional<Duration> retryAfter(int status, ClassicHttpResponse response) {
    if (status != 429 && status != 503) {
      return Optional.empty();
    }
    Header header = response.getFirstHeader("Retry-After");
    String value = header == null ? null : header.getValue();
    if (value == null) {
      return Optional.empty();
    }
    String text = value.strip();
    if (DELTA_SECONDS.matcher(text).matches()) {
      long seconds;
      try {
        seconds = Long.parseLong(text);
      } catch (NumberFormatException e) {
        seconds = MAX_RETRY_AFTER_SECONDS;
      }
      return Optional.of(Duration.ofSeconds(Math.min(seconds, MAX_RETRY_AFTER_SECONDS)));
    }
    if (!text.endsWith(" GMT")) {
      return Optional.empty();
    }
    try {
      ZonedDateTime date = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME);
      long seconds = Duration.between(clock.instant(), date.toInstant()).toSeconds();
      return Optional.of(Duration.ofSeconds(Math.clamp(seconds, 0, MAX_RETRY_AFTER_SECONDS)));
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
  }

  @Override
  public void close() {
    deadlines.shutdownNow();
    Closer.closeQuietly(client);
  }
}

package com.taskora.notification.adapter.out.push;

import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.domain.model.EndpointAllowlist;
import com.taskora.notification.domain.push.PaddingRule;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushResult.FailureKind;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.HttpClientConnectionOperator;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.config.RegistryBuilder;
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
 * <p>Une échéance unique de 8 s borne chaque appel (N-ADR-10 point 1) : l'échange s'exécute dans un
 * fil virtuel attendu jusqu'à elle. Passée l'échéance, les gardes interdisent toute connexion,
 * poignée TLS et requête, même si le fil abandonné se débloque plus tard. Ce fil ne journalise rien
 * et garde son permis d'envoi tant qu'il n'a pas fini.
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

  /** Échéance de l'appel en cours ({@link System#nanoTime}), lue par les gardes. */
  private static final ScopedValue<Long> DEADLINE = ScopedValue.newInstance();

  private final CloseableHttpClient client;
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
    TlsSocketStrategy tls =
        guarded(ClientTlsStrategyBuilder.create().setSslContext(sslContext).buildClassic());
    // Ni propriétés système (aucun mandataire), ni redirection, ni nouvel essai.
    this.client =
        HttpClients.custom()
            .setConnectionManager(
                connectionManagerBuilder()
                    .setDnsResolver(dnsResolver)
                    .setTlsSocketStrategy(tls)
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
            // Dernière garde, connexion réutilisée comprise : avant le premier octet envoyé.
            .addExecInterceptorBefore(
                ChainElement.MAIN_TRANSPORT.name(),
                "push-deadline",
                (request, scope, chain) -> {
                  checkDeadline();
                  return chain.proceed(request, scope);
                })
            .build();
  }

  /**
   * Gestionnaire dont chaque connexion, adresse par adresse, commence par le contrôle de
   * l'échéance.
   */
  private static PoolingHttpClientConnectionManagerBuilder connectionManagerBuilder() {
    return new PoolingHttpClientConnectionManagerBuilder() {
      @Override
      protected HttpClientConnectionOperator createConnectionOperator(
          SchemePortResolver schemePortResolver,
          DnsResolver dnsResolver,
          TlsSocketStrategy tlsSocketStrategy) {
        return new DefaultHttpClientConnectionOperator(
            proxy -> {
              checkDeadline();
              return new Socket();
            },
            schemePortResolver,
            dnsResolver,
            RegistryBuilder.<TlsSocketStrategy>create()
                .register("https", tlsSocketStrategy)
                .build());
      }
    };
  }

  /** Aucune poignée TLS après l'échéance, ni de connexion rendue si elle tombe pendant. */
  private static TlsSocketStrategy guarded(TlsSocketStrategy delegate) {
    return (socket, target, port, attachment, context) -> {
      checkDeadline();
      SSLSocket secured = delegate.upgrade(socket, target, port, attachment, context);
      try {
        checkDeadline();
      } catch (InterruptedIOException e) {
        Closer.closeQuietly(secured);
        throw e;
      }
      return secured;
    };
  }

  private static void checkDeadline() throws InterruptedIOException {
    if (DEADLINE.isBound() && expired(DEADLINE.get())) {
      throw new InterruptedIOException("Échéance d'envoi atteinte.");
    }
  }

  private static boolean expired(long deadline) {
    return System.nanoTime() - deadline >= 0;
  }

  @Override
  public PushResult send(PushTarget target, byte[] payloadJson, Duration ttl, Urgency urgency) {
    final long deadline = System.nanoTime() + TOTAL_TIMEOUT.toNanoseconds();
    VapidJwtSigner vapid = signer;
    if (vapid == null) {
      return rejected(FailureKind.NOT_CONFIGURED, target.id());
    }
    // Recontrôle à chaque envoi, avant toute résolution (N-ADR-5 point 2).
    if (!EndpointAllowlist.isAllowed(target.endpoint())) {
      return rejected(FailureKind.NOT_ALLOWED, target.id());
    }
    URI uri = URI.create(target.endpoint());
    String host = String.valueOf(uri.getHost());
    if (payloadJson.length > PaddingRule.MAX_PAYLOAD_LENGTH) {
      return report(new PushResult.Failure(FailureKind.PAYLOAD_TOO_LARGE), host, target.id());
    }
    byte[] body;
    try {
      body = encryptor.encrypt(payloadJson, target.p256dh(), target.auth());
    } catch (IllegalArgumentException e) {
      return report(new PushResult.Failure(FailureKind.INVALID_SUBSCRIPTION), host, target.id());
    }
    HttpPost request = new HttpPost(uri);
    request.setHeader("TTL", Long.toString(ttl.toSeconds()));
    request.setHeader("Urgency", urgency.headerValue());
    request.setHeader("Authorization", vapid.authorization(target.endpoint()));
    request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_OCTET_STREAM, "aes128gcm"));

    return report(exchange(request, host, deadline), host, target.id());
  }

  /**
   * Attend un permis puis l'échange, au plus tard jusqu'à l'échéance. Le permis est rendu par le
   * fil d'envoi quand il a réellement fini, même après le retour de cette méthode.
   */
  private PushResult exchange(HttpPost request, String host, long deadline) {
    try {
      if (!permits.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
        return new PushResult.Failure(FailureKind.TIMEOUT);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return broken(deadline);
    }
    if (expired(deadline)) {
      permits.release();
      return new PushResult.Failure(FailureKind.TIMEOUT);
    }
    FutureTask<PushResult> task =
        new FutureTask<>(
            () -> ScopedValue.where(DEADLINE, deadline).call(() -> execute(request, host)));
    Thread.ofVirtual()
        .name("push-send")
        .start(() -> {
          try {
            task.run();
          } finally {
            permits.release();
          }
        });
    try {
      PushResult result = task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
      // Une panne provoquée par une garde ou un délai interne peut précéder le réveil de ce fil.
      return result instanceof PushResult.Failure && expired(deadline) ? broken(deadline) : result;
    } catch (TimeoutException e) {
      abort(task, request);
      return new PushResult.Failure(FailureKind.TIMEOUT);
    } catch (InterruptedException e) {
      abort(task, request);
      Thread.currentThread().interrupt();
      return broken(deadline);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof Error error) {
        throw error;
      }
      return broken(deadline);
    }
  }

  private static void abort(Future<PushResult> task, HttpPost request) {
    // L'interruption ferme le socket du fil virtuel ; l'annulation rend la connexion au pool.
    task.cancel(true);
    try {
      request.cancel();
    } catch (RuntimeException e) {
      // Course avec le fil d'envoi : le résultat de l'appel est déjà décidé.
    }
  }

  /** Panne sans cause réseau identifiée. */
  private static PushResult broken(long deadline) {
    return new PushResult.Failure(expired(deadline) ? FailureKind.TIMEOUT : FailureKind.IO);
  }

  /** Échange HTTP, dans le fil d'envoi : aucun journal ici. */
  private PushResult execute(HttpPost request, String host) {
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
      return result(status, retryAfter);
    } catch (IOException e) {
      return new PushResult.Failure(kind(e));
    } catch (RuntimeException e) {
      // Annulation concurrente comprise (N-ADR-10 point 4) ; le message n'est jamais journalisé.
      return new PushResult.Failure(FailureKind.IO);
    }
  }

  private static PushResult result(int status, Optional<Duration> retryAfter) {
    if (status >= 200 && status < 300) {
      return new PushResult.Delivered();
    }
    if (status == 404 || status == 410) {
      return new PushResult.Expired(status);
    }
    return new PushResult.Refused(status, retryAfter);
  }

  /** Refus avant tout examen de l'endpoint : l'id seul est journalisé. */
  private static PushResult rejected(FailureKind kind, long subscription) {
    LOG.warn("push en échec kind={} subscription={}", kind, subscription);
    return new PushResult.Failure(kind);
  }

  private static PushResult report(PushResult result, String host, long subscription) {
    switch (result) {
      case PushResult.Delivered delivered -> {
        // Succès : aucun journal.
      }
      case PushResult.Expired gone ->
          LOG.info(
              "push expiré status={} host={} subscription={}", gone.status(), host, subscription);
      case PushResult.Refused refused ->
          LOG.warn(
              "push refusé status={} host={} subscription={}",
              refused.status(),
              host,
              subscription);
      case PushResult.Failure failure ->
          LOG.warn(
              "push en échec kind={} host={} subscription={}", failure.kind(), host, subscription);
    }
    return result;
  }

  private static FailureKind kind(IOException e) {
    if (e instanceof PublicAddressDnsResolver.BlockedAddressException) {
      return FailureKind.BLOCKED_ADDRESS;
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
    Closer.closeQuietly(client);
  }
}

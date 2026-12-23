package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.application.port.in.LoginLimitUseCase;
import com.taskora.gateway.domain.loginlimit.LoginKeys;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Attempt;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import com.taskora.gateway.domain.routing.RequestPath;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Limite E9 sur {@code POST /api/auth/login} (G-ADR-14). Limite inactive : aucun corps n'est lu.
 * Active : au plus 64 Kio sont lus pour y trouver l'e-mail, puis le corps est relayé octet pour
 * octet. Si l'e-mail ne peut pas être lu, pour quelque raison que ce soit (corps trop grand
 * compris), la tentative compte dans le compteur commun.
 */
public final class LoginLimitFilter implements WebFilter, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger(LoginLimitFilter.class);
  private static final String LOGIN = "/api/auth/login";
  private static final int MAX_READ_BYTES = 64 * 1024;
  private static final byte[] REFUSAL =
      "{\"error\":\"Trop de tentatives de connexion. Réessayez plus tard.\"}"
          .getBytes(StandardCharsets.UTF_8);

  /** Même lecture que identity : objet strict, dernier doublon gagnant. */
  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  private final LoginLimitUseCase limit;

  /**
   * Crée le filtre.
   *
   * @param limit cas d'utilisation de la limite
   */
  public LoginLimitFilter(LoginLimitUseCase limit) {
    this.limit = limit;
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 5;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    if (!isLogin(exchange) || !limit.active()) {
      return chain.filter(exchange);
    }
    AtomicLong read = new AtomicLong();
    return exchange
        .getRequest()
        .getBody()
        .map(LoginLimitFilter::drain)
        // Une seule liste jusqu'à 64 Kio, puis un bloc par liste : la suite reste en flux.
        .bufferUntil(chunk -> read.addAndGet(chunk.length) > MAX_READ_BYTES)
        .switchOnFirst((first, all) -> {
          if (first.getThrowable() != null) {
            return all.then();
          }
          List<byte[]> head = first.get();
          String email = head == null ? null : email(head);
          return limited(exchange, chain, email, all.concatMapIterable(chunks -> chunks));
        })
        .then();
  }

  /** Toutes les écritures du chemin qu'un amont lirait comme la connexion. */
  private static boolean isLogin(ServerWebExchange exchange) {
    String rawPath = GatewayAttributes.rawPath(exchange);
    if (!HttpMethod.POST.equals(exchange.getRequest().getMethod())
        || !GatewayAttributes.isApi(rawPath)) {
      return false;
    }
    String path = RequestPath.canonical(rawPath);
    return LOGIN.equals(path) || (LOGIN + "/").equals(path);
  }

  private Mono<Void> limited(
      ServerWebExchange exchange, WebFilterChain chain, @Nullable String email, Flux<byte[]> body) {
    String ip = clientIp(exchange);
    return switch (limit.tryAcquire(email, ip)) {
      case Decision.Refused refused -> refuse(exchange, email, ip, refused.retryAfter());
      case Decision.Allowed allowed -> relay(exchange, chain, body, allowed.attempt());
    };
  }

  private static Mono<Void> relay(
      ServerWebExchange exchange, WebFilterChain chain, Flux<byte[]> body, Attempt attempt) {
    ServerHttpResponse response = exchange.getResponse();
    Flux<DataBuffer> replay = body.map(response.bufferFactory()::wrap);
    ServerWebExchange replayed =
        exchange
            .mutate()
            .request(
                new ServerHttpRequestDecorator(exchange.getRequest()) {
                  @Override
                  public Flux<DataBuffer> getBody() {
                    return replay;
                  }
                })
            .build();
    // Compté avant que le client voie la réponse, donc avant sa tentative suivante.
    response.beforeCommit(() -> {
      settle(attempt, response.getStatusCode());
      return Mono.empty();
    });
    // Client parti avant la réponse : un 401 déjà reçu compte quand même.
    return chain.filter(replayed).doFinally(signal -> settle(attempt, response.getStatusCode()));
  }

  private static void settle(Attempt attempt, @Nullable HttpStatusCode status) {
    if (status != null && status.value() == HttpStatus.UNAUTHORIZED.value()) {
      attempt.failed();
    } else if (status != null && status.is2xxSuccessful()) {
      attempt.succeeded();
    } else {
      attempt.released();
    }
  }

  private static Mono<Void> refuse(
      ServerWebExchange exchange, @Nullable String email, String ip, Duration retryAfter) {
    long seconds = Math.max(1, retryAfter.plusNanos(999_999_999).toSeconds());
    LOG.warn(
        "Connexion refusée (429) : ip={} email=#{} retry-after={}s",
        LoginKeys.truncatedIp(ip),
        email == null ? "-" : LoginKeys.emailFingerprint(email),
        seconds);
    ServerHttpResponse response = exchange.getResponse();
    response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
    HttpHeaders headers = response.getHeaders();
    headers.set(HttpHeaders.CONTENT_TYPE, "application/json");
    headers.set(HttpHeaders.CACHE_CONTROL, "no-cache, private");
    headers.set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
    headers.setContentLength(REFUSAL.length);
    return response.writeWith(Mono.just(response.bufferFactory().wrap(REFUSAL)));
  }

  /** {@code X-Real-IP}, réécrit par nginx ; {@code X-Forwarded-For} n'est jamais lu. */
  private static String clientIp(ServerWebExchange exchange) {
    String realIp = exchange.getRequest().getHeaders().getFirst("X-Real-IP");
    if (realIp != null) {
      return realIp.strip();
    }
    InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
    return remote == null || remote.getAddress() == null
        ? ""
        : remote.getAddress().getHostAddress();
  }

  private static byte[] drain(DataBuffer buffer) {
    byte[] bytes = new byte[buffer.readableByteCount()];
    buffer.read(bytes);
    DataBufferUtils.release(buffer);
    return bytes;
  }

  private static @Nullable String email(List<byte[]> head) {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    for (byte[] chunk : head) {
      body.writeBytes(chunk);
    }
    if (body.size() > MAX_READ_BYTES) {
      return null;
    }
    try {
      JsonNode email = MAPPER.readTree(body.toByteArray()).get("email");
      return email != null && email.isString() ? email.stringValue() : null;
    } catch (RuntimeException | StackOverflowError e) {
      // Aucun échec de lecture ne doit sortir la tentative du comptage. Rien n'est journalisé : le
      // message de Jackson cite des extraits du corps.
      return null;
    }
  }
}

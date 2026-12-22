package com.taskora.gateway.adapter.in.web;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.function.BiPredicate;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;
import reactor.netty.http.client.HttpClient;

/**
 * Relaie telle quelle une cible que {@link URI} refuse, comme nginx (G-ADR-5) : accolades et barre
 * verticale dans le chemin ; {@code %zz}, accolades, barre verticale, etc. dans la chaîne de
 * requête. Sans cela, WebFlux répond 400 avant tout filtre.
 *
 * <p>En entrée, la cible est échappée (les filtres décident sur cette forme, qui se décode comme
 * l'originale) et l'originale est mise de côté dans des en-têtes privés ; les en-têtes de ce nom
 * envoyés par le client sont toujours supprimés. En sortie, une partie n'est remise sous forme
 * brute que si la cible sortante en est exactement la forme échappée : la gateway n'envoie jamais
 * un autre chemin que celui sur lequel elle a décidé.
 */
@Component
public final class RawTargetPreservation
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory>, HttpClientCustomizer {
  private static final String PATH_HEADER = "X-Gateway-Raw-Path";
  private static final String QUERY_HEADER = "X-Gateway-Raw-Query";
  private static final String HANDLER = "gateway.raw-target";
  private static final String ALLOWED = "-._~!$&'()*+,;=:@/?[]%";

  @Override
  public void customize(NettyReactiveWebServerFactory factory) {
    factory.addServerCustomizers(server ->
        server.doOnChannelInit((observer, channel, address) ->
            channel.pipeline().addAfter(NettyPipeline.HttpCodec, HANDLER, new Escape())));
  }

  @Override
  public HttpClient customize(HttpClient client) {
    return client.doOnChannelInit(
        (observer, channel, address) -> channel.pipeline().addLast(HANDLER, new Restore()));
  }

  private static final class Escape extends ChannelDuplexHandler {
    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
      if (message instanceof HttpRequest request) {
        request.headers().remove(PATH_HEADER);
        request.headers().remove(QUERY_HEADER);
        Target target = Target.of(request.uri());
        String path = target.path();
        String query = target.query();
        if (needsEscaping(path)) {
          request.headers().set(PATH_HEADER, path);
          path = escapePath(path);
        }
        if (query != null && !isValidQuery(query)) {
          request.headers().set(QUERY_HEADER, query);
          query = escapeQuery(query);
        }
        request.setUri(new Target(path, query).toString());
      }
      super.channelRead(context, message);
    }
  }

  private static final class Restore extends ChannelDuplexHandler {
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      if (message instanceof HttpRequest request) {
        Target target = Target.of(request.uri());
        String query = target.query();
        if (query != null) {
          query = restored(request, QUERY_HEADER, query, Restore::matchesQuery);
        }
        String path = restored(request, PATH_HEADER, target.path(), Restore::matchesPath);
        request.headers().remove(PATH_HEADER);
        request.headers().remove(QUERY_HEADER);
        request.setUri(new Target(path, query).toString());
      }
      super.write(context, message, promise);
    }

    /** La forme brute mise de côté si {@code sent} en est la forme échappée, sinon {@code sent}. */
    private static String restored(
        HttpRequest request, String header, String sent, BiPredicate<String, String> matches) {
      String raw = request.headers().get(header);
      return raw != null && matches.test(raw, sent) ? raw : sent;
    }

    private static boolean matchesPath(String raw, String sent) {
      return sent.equals(escapePath(raw));
    }

    private static boolean matchesQuery(String raw, String sent) {
      return sent.equals(escapeQuery(raw));
    }
  }

  /** Cible de la ligne de requête, coupée au premier {@code ?}. */
  private record Target(String path, @Nullable String query) {
    static Target of(String uri) {
      int mark = uri.indexOf('?');
      return mark < 0
          ? new Target(uri, null)
          : new Target(uri.substring(0, mark), uri.substring(mark + 1));
    }

    @Override
    public String toString() {
      return query == null ? path : path + "?" + query;
    }
  }

  /**
   * Seule la forme « chemin » est traitée. Après un {@code #}, {@link URI} ne voit plus qu'un
   * fragment : la cible reste telle quelle.
   */
  private static boolean needsEscaping(String path) {
    return path.startsWith("/")
        && path.indexOf('#') < 0
        && (path.indexOf('{') >= 0 || path.indexOf('}') >= 0 || path.indexOf('|') >= 0);
  }

  /** N'échappe que {@code { } |} : tout le reste du chemin est inchangé. */
  private static String escapePath(String path) {
    return path.replace("{", "%7B").replace("}", "%7D").replace("|", "%7C");
  }

  private static boolean isValidQuery(String query) {
    try {
      new URI("http://gateway/?" + query);
      return true;
    } catch (URISyntaxException e) {
      return false;
    }
  }

  /** Échappe tout octet hors de la grammaire d'une requête, {@code %} compris. */
  private static String escapeQuery(String query) {
    StringBuilder escaped = new StringBuilder();
    for (byte b : query.getBytes(StandardCharsets.ISO_8859_1)) {
      char c = (char) (b & 0xff);
      boolean plain =
          c < 128 && c != '%' && (Character.isLetterOrDigit(c) || ALLOWED.indexOf(c) >= 0);
      escaped.append(plain ? String.valueOf(c) : String.format("%%%02X", b & 0xff));
    }
    return escaped.toString();
  }
}

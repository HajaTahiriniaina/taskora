package com.taskora.gateway.adapter.in.web;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.util.AttributeKey;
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
 * Relaie telle quelle une cible que {@link URI} refuse ou altère, comme nginx (G-ADR-5) :
 * accolades, crochets et barre verticale dans le chemin ; {@code %zz}, accolades, barre verticale,
 * etc. dans la chaîne de requête ; octets non ASCII bruts dans les deux. Sans cela, WebFlux répond
 * 400 avant tout filtre, ou l'amont reçoit des octets doublement encodés.
 *
 * <p>En entrée, la cible est échappée (les filtres décident sur cette forme, qui se décode comme
 * l'originale) et l'originale est mise de côté dans des en-têtes privés ; les en-têtes de ce nom
 * envoyés par le client sont toujours supprimés. En sortie, une partie n'est remise sous forme
 * brute que si la cible sortante en est exactement la forme échappée : la gateway n'envoie jamais
 * un autre chemin que celui sur lequel elle a décidé.
 *
 * <p>Netty lit la ligne de requête à raison d'un caractère par octet mais l'écrit en UTF-8. Quand
 * la cible restaurée contient des octets non ASCII, la ligne de requête déjà encodée est donc
 * remplacée par la même, encodée en ISO-8859-1.
 */
@Component
public final class RawTargetPreservation
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory>, HttpClientCustomizer {
  private static final String PATH_HEADER = "X-Gateway-Raw-Path";
  private static final String QUERY_HEADER = "X-Gateway-Raw-Query";
  private static final String HANDLER = "gateway.raw-target";
  private static final String LINE_HANDLER = "gateway.raw-request-line";
  private static final AttributeKey<String> RAW_LINE = AttributeKey.valueOf(LINE_HANDLER);
  private static final String ALLOWED = "-._~!$&'()*+,;=:@/?[]%";

  @Override
  public void customize(NettyReactiveWebServerFactory factory) {
    factory.addServerCustomizers(server ->
        server.doOnChannelInit((observer, channel, address) ->
            channel.pipeline().addAfter(NettyPipeline.HttpCodec, HANDLER, new Escape())));
  }

  @Override
  public HttpClient customize(HttpClient client) {
    return client.doOnChannelInit((observer, channel, address) -> {
      // Sortant : Restore voit la requête avant le codec, RequestLine voit ses octets après lui.
      channel.pipeline().addBefore(NettyPipeline.HttpCodec, LINE_HANDLER, new RequestLine());
      channel.pipeline().addLast(HANDLER, new Restore());
    });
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
        if (query != null && (hasNonAscii(query) || !isValidQuery(query))) {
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
        String uri = new Target(path, query).toString();
        request.setUri(uri);
        // Chaîne vide : la ligne encodée par le codec est déjà la bonne.
        String line =
            hasNonAscii(uri)
                ? request.method().name() + " " + uri + " " + request.protocolVersion().text()
                : "";
        context.channel().attr(RAW_LINE).set(line);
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

  /** Réécrit en ISO-8859-1 la ligne de requête que le codec vient d'encoder en UTF-8. */
  private static final class RequestLine extends ChannelOutboundHandlerAdapter {
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      Object out = message;
      if (message instanceof ByteBuf encoded) {
        String line = context.channel().attr(RAW_LINE).getAndSet("");
        if (line != null && !line.isEmpty()) {
          out = withRequestLine(context, encoded, line);
        }
      }
      super.write(context, out, promise);
    }

    private static ByteBuf withRequestLine(
        ChannelHandlerContext context, ByteBuf encoded, String line) {
      int end = encoded.indexOf(encoded.readerIndex(), encoded.writerIndex(), (byte) '\r');
      ByteBuf head = context.alloc().buffer();
      head.writeCharSequence(line, StandardCharsets.ISO_8859_1);
      head.writeBytes(encoded, end, encoded.writerIndex() - end);
      encoded.release();
      return head;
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
        && (path.indexOf('{') >= 0
            || path.indexOf('}') >= 0
            || path.indexOf('|') >= 0
            || path.indexOf('[') >= 0
            || path.indexOf(']') >= 0
            || hasNonAscii(path));
  }

  private static boolean hasNonAscii(String text) {
    return text.chars().anyMatch(c -> c >= 128);
  }

  /** N'échappe que {@code { } [ ] |} et les octets non ASCII : le reste du chemin est inchangé. */
  private static String escapePath(String path) {
    StringBuilder escaped = new StringBuilder();
    for (int i = 0; i < path.length(); i++) {
      char c = path.charAt(i);
      if (c >= 128 || "{}[]|".indexOf(c) >= 0) {
        escaped.append(percent(c));
      } else {
        escaped.append(c);
      }
    }
    return escaped.toString();
  }

  /** Un caractère de la ligne de requête vaut un octet (lecture ISO-8859-1 par Netty). */
  private static String percent(int octet) {
    return String.format("%%%02X", octet & 0xff);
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
      escaped.append(plain ? String.valueOf(c) : percent(b));
    }
    return escaped.toString();
  }
}

package com.taskora.gateway.adapter.in.web;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;
import reactor.netty.http.client.HttpClient;

/**
 * Relaie telle quelle une chaîne de requête que {@link URI} refuse ({@code %zz}, accolades, barre
 * verticale), comme nginx (G-ADR-5). Sans cela, WebFlux répond 400 avant tout filtre. En entrée, la
 * chaîne est échappée et l'originale mise de côté dans un en-tête privé ; en sortie, elle est
 * remise et l'en-tête retiré. Un en-tête de ce nom envoyé par le client est toujours supprimé.
 */
@Component
public final class RawQueryPreservation
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory>, HttpClientCustomizer {
  private static final String HEADER = "X-Gateway-Raw-Query";
  private static final String HANDLER = "gateway.raw-query";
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
        request.headers().remove(HEADER);
        String target = request.uri();
        int mark = target.indexOf('?');
        if (mark >= 0 && !isValidQuery(target.substring(mark + 1))) {
          String query = target.substring(mark + 1);
          request.headers().set(HEADER, query);
          request.setUri(target.substring(0, mark + 1) + escape(query));
        }
      }
      super.channelRead(context, message);
    }
  }

  private static final class Restore extends ChannelDuplexHandler {
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      if (message instanceof HttpRequest request) {
        String query = request.headers().get(HEADER);
        if (query != null) {
          request.headers().remove(HEADER);
          String target = request.uri();
          request.setUri(target.substring(0, target.indexOf('?') + 1) + query);
        }
      }
      super.write(context, message, promise);
    }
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
  private static String escape(String query) {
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

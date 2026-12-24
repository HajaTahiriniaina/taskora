package com.taskora.gateway.adapter.in.web;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.util.AsciiString;
import java.util.List;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;
import reactor.netty.http.client.HttpClient;

/**
 * La gateway n'invente ni {@code User-Agent} ni {@code Accept} (G-ADR-5) : le client Reactor Netty
 * ajoute les siens quand la requête n'en porte pas.
 *
 * <p>En entrée, un en-tête privé note que le client a envoyé l'en-tête ; ceux de ce nom reçus du
 * client sont toujours supprimés. En sortie, l'en-tête sans sa note est retiré. Si la note se perd,
 * l'en-tête n'est donc jamais ajouté.
 */
@Component
public final class ClientHeaderPreservation
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory>, HttpClientCustomizer {
  private static final String HANDLER = "gateway.client-headers";

  private static final List<Kept> KEPT =
      List.of(
          new Kept(HttpHeaderNames.USER_AGENT, "X-Gateway-Keep-User-Agent"),
          new Kept(HttpHeaderNames.ACCEPT, "X-Gateway-Keep-Accept"));

  @Override
  public void customize(NettyReactiveWebServerFactory factory) {
    factory.addServerCustomizers(server ->
        server.doOnChannelInit((observer, channel, address) ->
            channel.pipeline().addAfter(NettyPipeline.HttpCodec, HANDLER, new Mark())));
  }

  @Override
  public HttpClient customize(HttpClient client) {
    return client.doOnChannelInit(
        (observer, channel, address) -> channel.pipeline().addLast(HANDLER, new Strip()));
  }

  private static final class Mark extends ChannelDuplexHandler {
    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
      if (message instanceof HttpRequest request) {
        HttpHeaders headers = request.headers();
        for (Kept kept : KEPT) {
          headers.remove(kept.mark());
          // Nommé dans « Connection », l'en-tête est retiré par le relais : il ne revient pas.
          if (headers.contains(kept.name()) && !isHopByHop(headers, kept.name())) {
            headers.set(kept.mark(), "1");
          }
        }
      }
      super.channelRead(context, message);
    }

    private static boolean isHopByHop(HttpHeaders headers, AsciiString name) {
      return headers.containsValue(HttpHeaderNames.CONNECTION, name, true);
    }
  }

  private static final class Strip extends ChannelDuplexHandler {
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      if (message instanceof HttpRequest request) {
        for (Kept kept : KEPT) {
          if (!request.headers().contains(kept.mark())) {
            request.headers().remove(kept.name());
          }
          request.headers().remove(kept.mark());
        }
      }
      super.write(context, message, promise);
    }
  }

  /** En-tête du client et note privée qui atteste sa présence. */
  private record Kept(AsciiString name, String mark) {}
}

package com.taskora.gateway.adapter.in.web;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpStatusClass;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.ReferenceCountUtil;
import java.nio.channels.ClosedChannelException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;

/**
 * Un corps de requête que Netty ne sait pas décoder n'est jamais une fin de corps (G-ADR-11).
 *
 * <p>Netty le signale par un dernier bloc vide marqué en échec, que le serveur prendrait pour la
 * fin normale : l'amont recevrait une requête complète au corps vide. Ce bloc est retenu ici, le
 * client reçoit 400 au corps vide si la réponse n'a pas commencé, puis la connexion est fermée. La
 * fermeture met le flux du corps en erreur : la requête vers l'amont est coupée sans bloc final.
 */
@Component
public final class RequestFramingGuard
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory> {
  private static final Logger LOG = LoggerFactory.getLogger(RequestFramingGuard.class);
  private static final String HANDLER = "gateway.framing-guard";

  @Override
  public void customize(NettyReactiveWebServerFactory factory) {
    factory.addServerCustomizers(server ->
        server.doOnChannelInit((observer, channel, address) ->
            channel.pipeline().addAfter(NettyPipeline.HttpCodec, HANDLER, new Guard())));
  }

  /** Une instance par connexion, appelée sur son seul fil. */
  private static final class Guard extends ChannelDuplexHandler {
    private long requests;
    private long responses;
    private boolean refused;

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
      if (refused) {
        ReferenceCountUtil.release(message);
        return;
      }
      if (message instanceof HttpRequest) {
        // Une tête invalide est traitée par le serveur (400).
        requests++;
      } else if (message instanceof HttpContent content && content.decoderResult().isFailure()) {
        ReferenceCountUtil.release(message);
        refuse(context);
        return;
      }
      super.channelRead(context, message);
    }

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      if (refused) {
        ReferenceCountUtil.release(message);
        promise.tryFailure(new ClosedChannelException());
        return;
      }
      if (message instanceof HttpResponse response
          && response.status().codeClass() != HttpStatusClass.INFORMATIONAL) {
        responses++;
      }
      super.write(context, message, promise);
    }

    private void refuse(ChannelHandlerContext context) {
      refused = true;
      LOG.warn("Corps de requête mal formé : requête refusée");
      // 400 seulement si la requête fautive est la prochaine à recevoir sa réponse.
      if (responses != requests - 1) {
        context.close();
        return;
      }
      FullHttpResponse response =
          new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.BAD_REQUEST);
      response.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, 0);
      response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
      context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }
  }
}

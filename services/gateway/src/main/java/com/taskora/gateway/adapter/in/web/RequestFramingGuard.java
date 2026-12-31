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
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.util.ReferenceCountUtil;
import java.nio.channels.ClosedChannelException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.reactor.netty.NettyReactiveWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;

/**
 * Requêtes mal formées. Un corps de requête que Netty ne sait pas décoder n'est jamais une fin de
 * corps (G-ADR-11).
 *
 * <p>Netty le signale par un dernier bloc vide marqué en échec, que le serveur prendrait pour la
 * fin normale : l'amont recevrait une requête complète au corps vide. Ce bloc est retenu ici, avec
 * tout ce qui arrive ensuite, et la requête fautive n'est donc jamais terminée vers l'amont.
 *
 * <p>Requêtes en pipeline : tant qu'une réponse antérieure est due, rien n'est écrit ni fermé.
 * Ensuite le client reçoit 400 au corps vide, si la réponse de la requête fautive n'a pas commencé,
 * puis la connexion est fermée. La fermeture met le flux du corps en erreur : la requête vers
 * l'amont est coupée sans bloc final. Une réponse antérieure qui ne vient pas reste soumise au
 * délai de réponse de l'amont, qui produit lui-même la réponse attendue. Une tête invalide placée
 * derrière une réponse due est traitée de même.
 *
 * <p>Ce 400 ne passe par aucun filtre : il porte ici les en-têtes CORS de la requête fautive
 * (G-ADR-17), jamais d'une précédente.
 */
@Component
public final class RequestFramingGuard
    implements WebServerFactoryCustomizer<NettyReactiveWebServerFactory> {
  private static final Logger LOG = LoggerFactory.getLogger(RequestFramingGuard.class);
  private static final String HANDLER = "gateway.framing-guard";

  private final CorsPolicy cors;

  RequestFramingGuard(CorsPolicy cors) {
    this.cors = cors;
  }

  @Override
  public void customize(NettyReactiveWebServerFactory factory) {
    factory.addServerCustomizers(server ->
        server.doOnChannelInit((observer, channel, address) ->
            channel.pipeline().addAfter(NettyPipeline.HttpCodec, HANDLER, new Guard(cors))));
  }

  /**
   * Une instance par connexion, appelée sur son seul fil. Placée contre le codec : elle voit les
   * requêtes dès leur décodage, avant la file d'attente du pipeline, et les réponses au moment où
   * elles partent.
   */
  private static final class Guard extends ChannelDuplexHandler {
    private final CorsPolicy cors;

    /** Origine CORS admise de la dernière requête lue. */
    private @Nullable String corsOrigin;

    /** Têtes de requête lues. */
    private long requests;

    /** Réponses finales commencées, puis entièrement écrites. */
    private long started;

    private long completed;

    /** La réponse en cours d'écriture est provisoire (1xx). */
    private boolean interim;

    /** La dernière réponse annonce la fermeture : plus aucune autre ne doit suivre. */
    private boolean closing;

    /** La dernière requête lue est mal formée : plus rien de reçu n'est transmis. */
    private boolean faulty;

    /** La connexion est condamnée : plus rien n'est écrit. */
    private boolean sealed;

    Guard(CorsPolicy cors) {
      this.cors = cors;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
      if (faulty) {
        ReferenceCountUtil.release(message);
        return;
      }
      if (message instanceof HttpRequest request) {
        requests++;
        // Une tête refusée par Netty n'a pas de CORS.
        corsOrigin =
            request.decoderResult().isFailure()
                ? null
                : cors.allowedOrigin(
                    request.uri(), request.headers().getAll(HttpHeaderNames.ORIGIN));
        // Seule dans le pipeline, une tête invalide est traitée par le serveur (400, 414, 431).
        // Derrière une réponse due, il la ferait suivre d'une fermeture sans réponse.
        if (request.decoderResult().isFailure() && completed < requests - 1) {
          refuse(context, message);
          return;
        }
      } else if (message instanceof HttpContent content && content.decoderResult().isFailure()) {
        refuse(context, message);
        return;
      }
      super.channelRead(context, message);
    }

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
        throws Exception {
      if (sealed) {
        ReferenceCountUtil.release(message);
        promise.tryFailure(new ClosedChannelException());
        return;
      }
      if (message instanceof HttpResponse response) {
        interim = response.status().codeClass() == HttpStatusClass.INFORMATIONAL;
        if (!interim) {
          started++;
          closing = !HttpUtil.isKeepAlive(response);
        }
      }
      // Lu avant l'écriture, qui peut libérer le message.
      boolean last = message instanceof LastHttpContent && !interim;
      super.write(context, message, promise);
      if (last) {
        completed++;
        if (faulty) {
          refuseWhenDue(context);
        }
      }
    }

    private void refuse(ChannelHandlerContext context, Object message) {
      ReferenceCountUtil.release(message);
      faulty = true;
      LOG.warn("Requête mal formée : refusée");
      refuseWhenDue(context);
    }

    /** Refuse la requête fautive dès que toutes les réponses antérieures sont écrites. */
    private void refuseWhenDue(ChannelHandlerContext context) {
      if (completed < requests - 1) {
        return;
      }
      sealed = true;
      if (started >= requests) {
        context.close();
        return;
      }
      // Après une réponse qui annonce la fermeture, le serveur ferme lui-même la connexion.
      if (closing) {
        return;
      }
      FullHttpResponse response =
          new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.BAD_REQUEST);
      response.headers().setInt(HttpHeaderNames.CONTENT_LENGTH, 0);
      response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
      String origin = corsOrigin;
      if (origin != null) {
        response.headers().set(HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
        response
            .headers()
            .set(HttpHeaderNames.ACCESS_CONTROL_EXPOSE_HEADERS, CorsPolicy.EXPOSED_HEADERS);
        response.headers().set(HttpHeaderNames.VARY, HttpHeaderNames.ORIGIN);
      }
      // Le vidage emporte aussi la fin de la réponse précédente.
      context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }
  }
}

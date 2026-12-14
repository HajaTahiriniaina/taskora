package com.taskora.attachment.config;

import com.taskora.attachment.adapter.in.web.RoutingMarkerFilter;
import com.taskora.attachment.adapter.in.web.WebErrors;
import java.nio.ByteBuffer;
import java.util.Locale;
import org.apache.coyote.ActionCode;
import org.apache.coyote.Adapter;
import org.apache.coyote.Request;
import org.apache.coyote.Response;
import org.apache.tomcat.util.buf.MessageBytes;
import org.apache.tomcat.util.net.SocketEvent;

/**
 * Répond avant le conteneur aux cibles que Tomcat refuserait lui-même par un 400 sans corps : octet
 * nul, barre oblique inverse, remontée au-dessus de la racine ({@code ..}), octets non ASCII bruts.
 * nginx les laisse passer ; le service répond comme pour une route inexistante de la zone (404 HTML
 * de Symfony sous {@code /uploads}, 404 JSON sous {@code /api}). Aucune donnée de la requête
 * d'origine n'est conservée ni journalisée.
 */
final class RejectedTargetAdapter implements Adapter {
  private static final String NO_CACHE = "no-cache, private";

  private final Adapter delegate;
  private final boolean marker;

  RejectedTargetAdapter(Adapter delegate, boolean marker) {
    this.delegate = delegate;
    this.marker = marker;
  }

  @Override
  public void service(Request req, Response res) throws Exception {
    MessageBytes target = req.requestURI();
    if (target.isNull()) {
      // Ligne de requête refusée par Tomcat (octets non ASCII) : même réponse qu'une clé hors
      // motif.
      if (res.getStatus() == 400 && !req.method().isNull()) {
        answer(req, res, true);
        return;
      }
    } else {
      String raw = target.toString();
      if (rejected(raw)) {
        answer(req, res, !raw.startsWith("/api/"));
        return;
      }
    }
    delegate.service(req, res);
  }

  /** Répond 404 comme une route inexistante : page HTML de Symfony ou JSON, sans corps en HEAD. */
  private void answer(Request req, Response res, boolean html) throws Exception {
    byte[] body = html ? WebErrors.page(404) : WebErrors.jsonBody(WebErrors.NOT_FOUND);
    res.setStatus(404);
    res.setHeader("Cache-Control", NO_CACHE);
    res.setContentType(html ? "text/html; charset=UTF-8" : "application/json");
    res.setContentLength(body.length);
    if (marker) {
      res.setHeader(RoutingMarkerFilter.HEADER, RoutingMarkerFilter.VALUE);
    }
    res.action(ActionCode.COMMIT, res);
    if (!req.method().equals("HEAD")) {
      res.doWrite(ByteBuffer.wrap(body));
    }
    res.action(ActionCode.CLOSE, res);
  }

  /** Vrai si Tomcat refuserait cette cible brute. */
  static boolean rejected(String raw) {
    String path = raw;
    if (path.indexOf('\0') >= 0
        || path.indexOf('\\') >= 0
        || path.toLowerCase(Locale.ROOT).contains("%00")) {
      return true;
    }
    return escapesRoot(path);
  }

  /**
   * Normalisation de Tomcat : paramètres de chemin ({@code ;…}) retirés par segment, {@code %xx}
   * décodés sauf {@code %2F} (conservé), puis {@code ..} qui remonte au-dessus de la racine.
   */
  private static boolean escapesRoot(String path) {
    int depth = 0;
    for (String segment : path.split("/", -1)) {
      int params = segment.indexOf(';');
      String name = decode(params < 0 ? segment : segment.substring(0, params));
      if ("..".equals(name)) {
        depth--;
        if (depth < 0) {
          return true;
        }
      } else if (!name.isEmpty() && !".".equals(name)) {
        depth++;
      }
    }
    return false;
  }

  /** Seuls les points encodés comptent pour reconnaître {@code ..}. */
  private static String decode(String segment) {
    return segment.replace("%2e", ".").replace("%2E", ".");
  }

  @Override
  public boolean prepare(Request req, Response res) throws Exception {
    return delegate.prepare(req, res);
  }

  @Override
  public boolean asyncDispatch(Request req, Response res, SocketEvent status) throws Exception {
    return delegate.asyncDispatch(req, res, status);
  }

  @Override
  public void log(Request req, Response res, long time) {
    delegate.log(req, res, time);
  }

  @Override
  public void checkRecycled(Request req, Response res) {
    delegate.checkRecycled(req, res);
  }

  @Override
  public String getDomain() {
    return delegate.getDomain();
  }
}

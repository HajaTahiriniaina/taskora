package com.taskora.notification.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Routage de {@code /api/notifications} <b>avant</b> l'authentification, comme Symfony (N-ADR-11
 * point 2) : chemin hors des 5 gabarits → 404 {@code Ressource introuvable.} (N-DV-10) ; gabarit
 * connu, méthode non servie → 405 avec le corps de Symfony, sans en-tête {@code Allow} ; {@code
 * HEAD} suit {@code GET} ; {@code GET}/{@code HEAD} d'un gabarit servi en {@code GET} suivi de
 * barres finales → 301 du {@code RedirectableUrlMatcher} de Symfony. Ce filtre ne fait que refuser
 * ou rediriger : l'autorisation reste décidée par la chaîne de sécurité, sur le chemin routé.
 *
 * <p>C'est aussi le dernier rempart de la zone : une exception qui traverse la chaîne (base
 * injoignable pendant la résolution du compte, clé JWT illisible) devient le 500 du contrat, et le
 * journal ne porte que le nom de classe.
 */
public final class NotificationRouteFilter extends OncePerRequestFilter {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationRouteFilter.class);
  private static final String ROOT = "/api/notifications";
  private static final Pattern MARK_READ = Pattern.compile("/[^/]+/read");
  private static final Pattern ONE = Pattern.compile("/[^/]+");
  private static final Pattern GET_WITH_TRAILING_SLASH =
      Pattern.compile("(" + ROOT + "(?:/unread-count)?)/++");

  private static final String REDIRECT_BODY =
      """
      <!DOCTYPE html>
      <html>
          <head>
              <meta charset="UTF-8" />
              <meta http-equiv="refresh" content="0;url='%s'" />

              <title>Redirecting to %s</title>
          </head>
          <body>
              Redirecting to <a href="%s">%s</a>.
          </body>
      </html>\
      """;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    if (!ROOT.equals(path) && !path.startsWith(ROOT + "/")) {
      chain.doFilter(request, response);
      return;
    }
    String method = request.getMethod();
    Matcher slashed = GET_WITH_TRAILING_SLASH.matcher(path);
    if (isGet(method) && slashed.matches()) {
      redirect(request, response, path.substring(0, slashed.end(1)));
      return;
    }
    String allow = refusedWith(method, path.substring(ROOT.length()));
    if (allow == null) {
      forward(request, response, chain);
    } else if (allow.isEmpty()) {
      JsonResponses.error(response, 404, JsonResponses.NOT_FOUND);
    } else {
      JsonResponses.error(
          response,
          405,
          "No route found for \""
              + method
              + " http://"
              + host(request)
              + path
              + "\": Method Not Allowed (Allow: "
              + allow
              + ")");
    }
  }

  /**
   * Décision de routage.
   *
   * @return {@code null} si la requête est servie, vide si le chemin est inconnu, sinon les
   *     méthodes du 405
   */
  private static @Nullable String refusedWith(String method, String suffix) {
    boolean get = isGet(method);
    boolean post = "POST".equals(method);
    boolean delete = "DELETE".equals(method);
    return switch (suffix) {
      case "" -> get ? null : "GET";
      // DELETE est servi par le gabarit /{id} (identifiant non canonique, 404 après le jeton).
      case "/unread-count" -> get || delete ? null : "GET, DELETE";
      case "/read-all" -> post || delete ? null : "POST, DELETE";
      default -> {
        if (MARK_READ.matcher(suffix).matches()) {
          yield post ? null : "POST";
        }
        if (ONE.matcher(suffix).matches()) {
          yield delete ? null : "DELETE";
        }
        yield "";
      }
    };
  }

  private static boolean isGet(String method) {
    return "GET".equals(method) || "HEAD".equals(method);
  }

  /**
   * 301 de {@code RedirectController::urlRedirectAction} : URL absolue, requête conservée, corps de
   * {@code RedirectResponse}, sans {@code Cache-Control}.
   */
  private static void redirect(
      HttpServletRequest request, HttpServletResponse response, String path) throws IOException {
    String scheme = request.getScheme();
    String host = host(request).toLowerCase(Locale.ROOT);
    if ("https".equals(scheme) && host.endsWith(":443")) {
      host = host.substring(0, host.length() - 4);
    }
    String query = request.getQueryString();
    String suffix = "";
    if (query != null && !query.isEmpty()) {
      // En PHP la chaîne "0" est fausse : Symfony prend alors la requête normalisée, "0=".
      suffix = "?" + ("0".equals(query) ? "0=" : query);
    }
    String url = scheme + "://" + host + path + suffix;
    byte[] body = REDIRECT_BODY.replace("%s", escape(url)).getBytes(StandardCharsets.UTF_8);
    response.setStatus(301);
    response.setHeader("Location", url);
    response.setContentType("text/html; charset=utf-8");
    response.setContentLength(body.length);
    if (!"HEAD".equals(request.getMethod())) {
      response.getOutputStream().write(body);
    }
    response.flushBuffer();
  }

  /** {@code htmlspecialchars(…, ENT_QUOTES)} de PHP. */
  private static String escape(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#039;");
  }

  private static void forward(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException {
    try {
      chain.doFilter(request, response);
    } catch (ServletException | RuntimeException e) {
      LOG.error("unhandled error class={}", e.getClass().getName());
      if (!response.isCommitted()) {
        JsonResponses.error(response, 500, JsonResponses.INTERNAL);
      }
    }
  }

  /** Hôte de la requête ; le port n'apparaît que s'il n'est pas 80. */
  private static String host(HttpServletRequest request) {
    String header = request.getHeader("Host");
    String host =
        header == null || header.isEmpty()
            ? request.getServerName() + ":" + request.getServerPort()
            : header;
    return host.endsWith(":80") ? host.substring(0, host.length() - 3) : host;
  }
}

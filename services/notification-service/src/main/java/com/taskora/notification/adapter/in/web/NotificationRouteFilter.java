package com.taskora.notification.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.HtmlUtils;

/**
 * Routage de {@code /api/notifications} <b>avant</b> l'authentification, comme Symfony (N-ADR-11
 * point 2) : chemin hors des 5 gabarits → 404 {@code Ressource introuvable.} (N-DV-10) ; gabarit
 * connu, méthode non servie → 405 avec le corps de Symfony, sans en-tête {@code Allow} ; {@code
 * HEAD} suit {@code GET} ; {@code GET}/{@code HEAD} d'un gabarit servi en {@code GET} suivi de
 * barres finales → 301 du {@code RedirectableUrlMatcher} de Symfony, émis <b>après</b> le contrôle
 * du jeton (voir {@link TrailingSlashGateFilter}). L'autorisation reste décidée par la chaîne de
 * sécurité, sur le chemin routé.
 *
 * <p>C'est aussi le dernier rempart de la zone : une exception qui traverse la chaîne (base
 * injoignable pendant la résolution du compte, clé JWT illisible) devient le 500 du contrat, et le
 * journal ne porte que le nom de classe.
 */
public final class NotificationRouteFilter extends OncePerRequestFilter {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationRouteFilter.class);
  private static final String ROOT = "/api/notifications";
  private static final String PUSH_ROOT = "/api/push";
  private static final Pattern DEVICE_ID = Pattern.compile("/devices/[0-9]+");
  private static final Pattern DEVICE_SEGMENT = Pattern.compile("/devices/[^/]*");

  /** Chemin inconnu de la forme {@code /devices/<segment>} : 404 {@code Appareil introuvable.}. */
  private static final String UNKNOWN_DEVICE = "!device";

  private static final Pattern MARK_READ = Pattern.compile("/[^/]+/read");
  private static final Pattern ONE = Pattern.compile("/[^/]+");
  private static final Pattern GET_WITH_TRAILING_SLASH =
      Pattern.compile("(" + ROOT + "(?:/unread-count)?)/++");
  private static final Pattern PUSH_GET_WITH_TRAILING_SLASH =
      Pattern.compile("(" + PUSH_ROOT + ")/++");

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
    boolean push = PUSH_ROOT.equals(path) || path.startsWith(PUSH_ROOT + "/");
    if (!push && !ROOT.equals(path) && !path.startsWith(ROOT + "/")) {
      chain.doFilter(request, response);
      return;
    }
    String method = request.getMethod();
    Matcher slashed = (push ? PUSH_GET_WITH_TRAILING_SLASH : GET_WITH_TRAILING_SLASH).matcher(path);
    if (isGet(method) && slashed.matches()) {
      redirectAfterAuthentication(request, response, chain, path.substring(0, slashed.end(1)));
      return;
    }
    String allow =
        push
            ? pushRefusedWith(method, path.substring(PUSH_ROOT.length()))
            : refusedWith(method, path.substring(ROOT.length()));
    if (allow == null) {
      forward(request, response, chain);
    } else if (UNKNOWN_DEVICE.equals(allow)) {
      JsonResponses.error(response, 404, PushErrorHandler.DEVICE_NOT_FOUND);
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

  /**
   * Décision de routage de {@code /api/push} (N-ADR-12 point 3) : mêmes valeurs de retour que
   * {@link #refusedWith}, plus le 404 des appareils pour un segment hors {@code \d+}.
   */
  private static @Nullable String pushRefusedWith(String method, String suffix) {
    boolean post = "POST".equals(method);
    boolean delete = "DELETE".equals(method);
    return switch (suffix) {
      case "" -> isGet(method) ? null : "GET";
      case "/subscriptions" -> post || delete ? null : "POST, DELETE";
      case "/test" -> post ? null : "POST";
      default -> {
        if (DEVICE_ID.matcher(suffix).matches()) {
          yield delete ? null : "DELETE";
        }
        yield DEVICE_SEGMENT.matcher(suffix).matches() ? UNKNOWN_DEVICE : "";
      }
    };
  }

  private static boolean isGet(String method) {
    return "GET".equals(method) || "HEAD".equals(method);
  }

  /**
   * Fait passer la requête par la chaîne de sécurité ; un refus (401) est rendu tel quel. Jeton
   * valide : les en-têtes posés par la chaîne sont retirés, ceux posés avant elle sont conservés,
   * puis le 301 est écrit.
   */
  private static void redirectAfterAuthentication(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain, String path)
      throws IOException {
    Map<String, Collection<String>> before = new LinkedHashMap<>();
    for (String name : response.getHeaderNames()) {
      before.put(name, List.copyOf(response.getHeaders(name)));
    }
    forward(TrailingSlashGateFilter.pending(request, path), response, chain);
    if (!TrailingSlashGateFilter.authorized(request) || response.isCommitted()) {
      return;
    }
    response.reset();
    before.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
    redirect(request, response, path);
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
    byte[] body =
        REDIRECT_BODY.replace("%s", htmlSpecialChars(url)).getBytes(StandardCharsets.UTF_8);
    response.setStatus(301);
    response.setHeader("Location", url);
    response.setContentType("text/html; charset=utf-8");
    response.setContentLength(body.length);
    if (!"HEAD".equals(request.getMethod())) {
      response.getOutputStream().write(body);
    }
    response.flushBuffer();
  }

  /**
   * Équivalent de {@code htmlspecialchars(…, ENT_QUOTES)} de PHP. En UTF-8, {@code HtmlUtils}
   * n'échappe que les cinq caractères spéciaux ; l'apostrophe sort en {@code &#39;}, PHP écrit
   * {@code &#039;} (le remplacement est sûr : un {@code &#39;} d'entrée est déjà devenu {@code
   * &amp;#39;}).
   */
  private static String htmlSpecialChars(String value) {
    return HtmlUtils.htmlEscape(value, "UTF-8").replace("&#39;", "&#039;");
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

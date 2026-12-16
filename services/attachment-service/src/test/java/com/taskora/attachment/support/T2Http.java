package com.taskora.attachment.support;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Client HTTP des tests de T2 : corps multipart (écrit dans un fichier temporaire, jamais tenu en
 * mémoire : 100 Mio), JSON, méthodes quelconques. Les requêtes sans corps et les cibles brutes
 * passent par {@link RawHttp}.
 */
public final class T2Http {
  private static final HttpClient CLIENT =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  private T2Http() {}

  /** Partie multipart : {@code filename} nul pour un champ texte. */
  public record Part(String name, String filename, String contentType, byte[] bytes, Path file) {
    /** Fichier en mémoire. */
    public static Part file(String field, String filename, String contentType, byte[] bytes) {
      return new Part(field, filename, contentType, bytes, null);
    }

    /** Fichier lu depuis le disque (gros volumes). */
    public static Part fileFrom(String field, String filename, String contentType, Path file) {
      return new Part(field, filename, contentType, null, file);
    }

    /** Champ texte (pas de {@code filename}). */
    public static Part text(String field, String value) {
      return new Part(field, null, null, value.getBytes(StandardCharsets.UTF_8), null);
    }
  }

  /** Réponse. */
  public record Resp(int status, Map<String, List<String>> headers, byte[] body) {
    /** Première valeur d'un en-tête (nom insensible à la casse), ou nulle. */
    public String header(String name) {
      List<String> v = headers.get(name.toLowerCase(Locale.ROOT));
      return v == null || v.isEmpty() ? null : v.getFirst();
    }

    /** Corps en UTF-8. */
    public String text() {
      return new String(body, StandardCharsets.UTF_8);
    }

    /** Corps JSON. */
    public tools.jackson.databind.JsonNode json() {
      return PhpOracle.JSON.readTree(text());
    }
  }

  /** {@code POST} multipart authentifié (jeton nul : aucun en-tête {@code Authorization}). */
  public static Resp multipart(int port, String target, String token, List<Part> parts) {
    return multipart(port, "POST", target, token, parts);
  }

  /** Multipart avec une méthode donnée. */
  public static Resp multipart(
      int port, String method, String target, String token, List<Part> parts) {
    String boundary = "----att" + UUID.randomUUID().toString().replace("-", "");
    Path body = null;
    try {
      body = Files.createTempFile("att-t2-body-", ".tmp");
      try (OutputStream out = Files.newOutputStream(body)) {
        for (Part p : parts) {
          StringBuilder head = new StringBuilder("--").append(boundary).append("\r\n");
          head.append("Content-Disposition: form-data; name=\"").append(p.name()).append('"');
          if (p.filename() != null) {
            head.append("; filename=\"").append(p.filename()).append('"');
          }
          head.append("\r\n");
          if (p.contentType() != null) {
            head.append("Content-Type: ").append(p.contentType()).append("\r\n");
          }
          head.append("\r\n");
          out.write(head.toString().getBytes(StandardCharsets.UTF_8));
          if (p.file() != null) {
            Files.copy(p.file(), out);
          } else {
            out.write(p.bytes());
          }
          out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
      }
      HttpRequest.Builder b =
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target))
              .timeout(Duration.ofMinutes(5))
              .header("Content-Type", "multipart/form-data; boundary=" + boundary)
              .method(method, HttpRequest.BodyPublishers.ofFile(body));
      if (token != null) {
        b.header("Authorization", "Bearer " + token);
      }
      return send(b.build());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      if (body != null) {
        try {
          Files.deleteIfExists(body);
        } catch (IOException ignored) {
          // fichier de test
        }
      }
    }
  }

  /** Requête avec un corps brut et un {@code Content-Type} choisi (JSON, texte, etc.). */
  public static Resp body(
      int port, String method, String target, String token, String contentType, byte[] body) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target))
            .timeout(Duration.ofMinutes(2))
            .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
    if (contentType != null) {
      b.header("Content-Type", contentType);
    }
    if (token != null) {
      b.header("Authorization", "Bearer " + token);
    }
    return send(b.build());
  }

  /** {@code PATCH} JSON. */
  public static Resp patchJson(int port, String target, String token, String json) {
    return body(
        port, "PATCH", target, token, "application/json", json.getBytes(StandardCharsets.UTF_8));
  }

  /** {@code DELETE} sans corps. */
  public static Resp delete(int port, String target, String token) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target))
            .timeout(Duration.ofMinutes(2))
            .DELETE();
    if (token != null) {
      b.header("Authorization", "Bearer " + token);
    }
    return send(b.build());
  }

  private static Resp send(HttpRequest request) {
    try {
      HttpResponse<byte[]> r = CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
      Map<String, List<String>> headers = new LinkedHashMap<>();
      r.headers()
          .map()
          .forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), new ArrayList<>(v)));
      return new Resp(r.statusCode(), headers, r.body());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

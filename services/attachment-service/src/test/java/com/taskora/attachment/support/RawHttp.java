package com.taskora.attachment.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Client HTTP/1.1 minimal sur socket : envoie la cible <b>telle quelle</b> (aucune normalisation,
 * équivalent de {@code curl --path-as-is}), rend tous les en-têtes dans l'ordre reçu (doublons
 * compris) et dit si le corps est complet (connexion coupée avant {@code Content-Length} ou avant
 * le dernier bloc). Aucun suivi de redirection.
 */
public final class RawHttp {
  /** Hôte envoyé par défaut (le 405 de {@code /content} cite l'en-tête {@code Host}). */
  public static final String HOST = "taskora.exemple.test";

  private static final String LOOPBACK = "127.0.0.1";

  private RawHttp() {}

  /** En-tête reçu. */
  public record Header(String name, String value) {}

  /**
   * Réponse.
   *
   * @param status code
   * @param headers en-têtes dans l'ordre reçu
   * @param body corps décodé (fin de {@code chunked} retirée)
   * @param complete vrai si le corps annoncé a été reçu en entier (toujours vrai pour {@code HEAD})
   */
  public record Response(int status, List<Header> headers, byte[] body, boolean complete) {
    /** Première valeur d'un en-tête (nom insensible à la casse), ou nul. */
    public String header(String name) {
      for (Header h : headers) {
        if (h.name().equalsIgnoreCase(name)) {
          return h.value();
        }
      }
      return null;
    }

    /** Toutes les valeurs d'un en-tête. */
    public List<String> all(String name) {
      return headers.stream()
          .filter(h -> h.name().equalsIgnoreCase(name))
          .map(Header::value)
          .toList();
    }

    /** Noms des en-têtes en minuscules (ordre reçu, sans doublon). */
    public List<String> names() {
      return headers.stream().map(h -> h.name().toLowerCase(Locale.ROOT)).distinct().toList();
    }

    /** Corps en UTF-8. */
    public String text() {
      return new String(body, StandardCharsets.UTF_8);
    }
  }

  /** Corps lu en continu (volumes) : jamais conservé en mémoire. */
  public record Streamed(
      int status, List<Header> headers, long bytes, String sha256, boolean complete) {
    /** Première valeur d'un en-tête. */
    public String header(String name) {
      for (Header h : headers) {
        if (h.name().equalsIgnoreCase(name)) {
          return h.value();
        }
      }
      return null;
    }
  }

  /**
   * Envoie une requête.
   *
   * @param port port de l'API
   * @param method méthode
   * @param target cible brute (chemin et requête)
   * @param headers en-têtes supplémentaires {@code "Nom: valeur"}
   * @return réponse
   */
  public static Response send(int port, String method, String target, String... headers) {
    return send(port, method, target.getBytes(StandardCharsets.UTF_8), headers);
  }

  /** Comme {@link #send(int, String, String, String...)} avec une cible en octets bruts. */
  public static Response send(int port, String method, byte[] target, String... headers) {
    return exchange(LOOPBACK, port, method, target, headers);
  }

  /** Comme {@link #send(int, String, String, String...)} vers un autre hôte (pile compat). */
  public static Response send(
      String host, int port, String method, String target, String... headers) {
    return exchange(host, port, method, target.getBytes(StandardCharsets.UTF_8), headers);
  }

  private static Response exchange(
      String host, int port, String method, byte[] target, String[] headers) {
    try (Socket socket = open(host, port)) {
      write(socket.getOutputStream(), method, target, headers);
      InputStream in = socket.getInputStream();
      int[] status = new int[1];
      List<Header> list = readHead(in, status);
      boolean head = "HEAD".equals(method) || status[0] == 204 || status[0] == 304;
      ByteArrayOutputStream body = new ByteArrayOutputStream();
      boolean complete = head || readBody(in, list, body, Long.MAX_VALUE, null);
      return new Response(status[0], list, body.toByteArray(), complete);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Lit le corps en continu (sha256, nombre d'octets) ; coupe la connexion après {@code
   * stopAfterBytes} octets si la valeur est positive.
   */
  public static Streamed stream(
      int port, String method, String target, long stopAfterBytes, String... headers) {
    try (Socket socket = open(LOOPBACK, port)) {
      write(socket.getOutputStream(), method, target.getBytes(StandardCharsets.UTF_8), headers);
      InputStream in = socket.getInputStream();
      int[] status = new int[1];
      List<Header> list = readHead(in, status);
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      long[] count = new long[1];
      boolean complete =
          readBody(
              in,
              list,
              null,
              stopAfterBytes > 0 ? stopAfterBytes : Long.MAX_VALUE,
              (buf, n) -> {
                sha.update(buf, 0, n);
                count[0] += n;
              });
      return new Streamed(
          status[0], list, count[0], HexFormat.of().formatHex(sha.digest()), complete);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Socket open(String host, int port) throws IOException {
    Socket socket = new Socket();
    socket.connect(new InetSocketAddress(host, port), 5000);
    socket.setSoTimeout(120_000);
    return socket;
  }

  private static void write(OutputStream out, String method, byte[] target, String[] headers)
      throws IOException {
    ByteArrayOutputStream req = new ByteArrayOutputStream();
    req.write((method + " ").getBytes(StandardCharsets.ISO_8859_1));
    req.write(target);
    req.write(" HTTP/1.1\r\n".getBytes(StandardCharsets.ISO_8859_1));
    boolean hasHost = false;
    StringBuilder rest = new StringBuilder();
    for (String h : headers) {
      if (h.toLowerCase(Locale.ROOT).startsWith("host:")) {
        hasHost = true;
      }
      rest.append(h).append("\r\n");
    }
    if (!hasHost) {
      req.write(("Host: " + HOST + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }
    req.write(rest.toString().getBytes(StandardCharsets.UTF_8));
    req.write("Connection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
    out.write(req.toByteArray());
    out.flush();
  }

  private static List<Header> readHead(InputStream in, int[] status) throws IOException {
    ByteArrayOutputStream head = new ByteArrayOutputStream();
    int state = 0;
    while (state < 4) {
      int b = in.read();
      if (b < 0) {
        throw new IOException("connexion fermée avant la fin des en-têtes");
      }
      head.write(b);
      if ((state % 2 == 0 && b == '\r') || (state % 2 == 1 && b == '\n')) {
        state++;
      } else {
        state = b == '\r' ? 1 : 0;
      }
    }
    String[] lines = head.toString(StandardCharsets.ISO_8859_1).split("\r\n");
    status[0] = Integer.parseInt(lines[0].split(" ")[1]);
    List<Header> out = new ArrayList<>();
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      if (colon > 0) {
        out.add(new Header(lines[i].substring(0, colon), lines[i].substring(colon + 1).trim()));
      }
    }
    return out;
  }

  /** Reçoit un morceau du corps. */
  @FunctionalInterface
  private interface Sink {
    void accept(byte[] buffer, int length);
  }

  private static boolean readBody(
      InputStream in, List<Header> headers, ByteArrayOutputStream keep, long limit, Sink sink)
      throws IOException {
    String te = null;
    String cl = null;
    for (Header h : headers) {
      if ("Transfer-Encoding".equalsIgnoreCase(h.name())) {
        te = h.value();
      } else if ("Content-Length".equalsIgnoreCase(h.name())) {
        cl = h.value();
      }
    }
    byte[] buf = new byte[64 * 1024];
    long total = 0;
    if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
      while (true) {
        String line = readLine(in);
        if (line == null) {
          return false;
        }
        int size = Integer.parseInt(line.split(";")[0].trim(), 16);
        if (size == 0) {
          return true;
        }
        long remaining = size;
        while (remaining > 0) {
          int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
          if (n < 0) {
            return false;
          }
          total += n;
          remaining -= n;
          consume(buf, n, keep, sink);
          if (total >= limit) {
            return false;
          }
        }
        if (readLine(in) == null) {
          return false;
        }
      }
    }
    long expected = cl == null ? Long.MAX_VALUE : Long.parseLong(cl);
    while (total < expected) {
      int n = in.read(buf, 0, (int) Math.min(buf.length, expected - total));
      if (n < 0) {
        return cl == null;
      }
      total += n;
      consume(buf, n, keep, sink);
      if (total >= limit && total < expected) {
        return false;
      }
    }
    return true;
  }

  private static void consume(byte[] buf, int n, ByteArrayOutputStream keep, Sink sink) {
    if (keep != null) {
      keep.write(buf, 0, n);
    }
    if (sink != null) {
      sink.accept(buf, n);
    }
  }

  private static String readLine(InputStream in) throws IOException {
    ByteArrayOutputStream line = new ByteArrayOutputStream();
    int prev = -1;
    while (true) {
      int b = in.read();
      if (b < 0) {
        return null;
      }
      if (b == '\n' && prev == '\r') {
        byte[] bytes = line.toByteArray();
        return new String(bytes, 0, bytes.length - 1, StandardCharsets.ISO_8859_1);
      }
      line.write(b);
      prev = b;
    }
  }
}

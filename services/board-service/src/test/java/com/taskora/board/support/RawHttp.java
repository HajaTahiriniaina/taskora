package com.taskora.board.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Client HTTP/1.1 minimal sur un {@link Socket} : la cible est envoyée <b>octet pour octet</b>.
 * RestAssured et {@code java.net.URI} réencodent ou refusent les crochets bruts et les pourcentages
 * mal formés (U19, U22) : ils ne permettent pas de les présenter à Tomcat.
 *
 * <p>Une réponse tronquée (corps plus court que {@code Content-Length}, dernier bloc absent) fait
 * échouer l'appel ; les délais de connexion et de lecture sont explicites.
 */
public final class RawHttp {
  private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
  private static final int READ_TIMEOUT_MILLIS = 30_000;

  private RawHttp() {}

  /**
   * Réponse brute.
   *
   * @param status statut de la ligne de statut
   * @param headers en-têtes (noms insensibles à la casse, dernière valeur)
   * @param body corps décodé en UTF-8 (blocs réassemblés si {@code chunked})
   */
  public record Reply(int status, Map<String, String> headers, String body) {
    /**
     * Valeur d'un en-tête.
     *
     * @param name nom, casse indifférente
     * @return valeur ou {@code null}
     */
    public @Nullable String header(String name) {
      return headers.get(name);
    }
  }

  /**
   * {@code GET target} sur la boucle locale, avec {@code Host}, {@code Authorization} et {@code
   * Connection: close}.
   *
   * @param port port du serveur
   * @param target cible de la ligne de requête, envoyée telle quelle (ASCII)
   * @param bearer jeton de {@code Authorization: Bearer …}
   * @return statut, en-têtes et corps
   */
  public static Reply get(int port, String target, String bearer) {
    if (!StandardCharsets.US_ASCII.newEncoder().canEncode(target)) {
      throw new IllegalArgumentException("la cible brute doit être en ASCII");
    }
    String request =
        "GET "
            + target
            + " HTTP/1.1\r\nHost: localhost:"
            + port
            + "\r\nAuthorization: Bearer "
            + bearer
            + "\r\nConnection: close\r\n\r\n";
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("localhost", port), CONNECT_TIMEOUT_MILLIS);
      socket.setSoTimeout(READ_TIMEOUT_MILLIS);
      OutputStream out = socket.getOutputStream();
      out.write(request.getBytes(StandardCharsets.US_ASCII));
      out.flush();
      return parse(readAll(socket.getInputStream()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Lit jusqu'à la fermeture. Quand Tomcat refuse une requête sans l'avoir lue en entier, la
   * fermeture peut arriver sous forme de réinitialisation : les octets déjà reçus sont gardés, et
   * {@link #parse} refuse une réponse incomplète.
   */
  private static byte[] readAll(InputStream in) throws IOException {
    ByteArrayOutputStream received = new ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    try {
      for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
        received.write(buffer, 0, n);
      }
    } catch (SocketException e) {
      if (received.size() == 0) {
        throw e;
      }
    }
    return received.toByteArray();
  }

  private static Reply parse(byte[] bytes) throws IOException {
    // ISO-8859-1 : un caractère par octet, les longueurs de Content-Length et des blocs sont
    // exactes
    String text = new String(bytes, StandardCharsets.ISO_8859_1);
    int end = text.indexOf("\r\n\r\n");
    if (end < 0) {
      throw new IOException("réponse sans fin d'en-têtes : " + text);
    }
    String[] lines = text.substring(0, end).split("\r\n");
    String[] statusLine = lines[0].split(" ", 3);
    if (statusLine.length < 2 || !statusLine[0].startsWith("HTTP/1.1")) {
      throw new IOException("ligne de statut inattendue : " + lines[0]);
    }
    Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (int i = 1; i < lines.length; i++) {
      int colon = lines[i].indexOf(':');
      headers.put(lines[i].substring(0, colon), lines[i].substring(colon + 1).strip());
    }
    String body = text.substring(end + 4);
    if ("chunked".equalsIgnoreCase(headers.get("Transfer-Encoding"))) {
      body = unchunk(body);
    } else if (headers.containsKey("Content-Length")) {
      int length = Integer.parseInt(headers.get("Content-Length"));
      if (body.length() != length) {
        throw new IOException("corps de " + body.length() + " octets, annoncé " + length);
      }
    }
    return new Reply(
        Integer.parseInt(statusLine[1]),
        headers,
        new String(body.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
  }

  private static String unchunk(String raw) throws IOException {
    StringBuilder out = new StringBuilder();
    int at = 0;
    while (true) {
      int eol = raw.indexOf("\r\n", at);
      if (eol < 0) {
        throw new IOException("réponse chunked tronquée");
      }
      int size = Integer.parseInt(raw.substring(at, eol).split(";", 2)[0].strip(), 16);
      if (size == 0) {
        return out.toString();
      }
      int start = eol + 2;
      if (start + size + 2 > raw.length()) {
        throw new IOException("bloc chunked tronqué");
      }
      out.append(raw, start, start + size);
      at = start + size + 2;
    }
  }
}

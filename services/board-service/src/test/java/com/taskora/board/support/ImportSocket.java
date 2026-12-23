package com.taskora.board.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code POST /internal/imports/trello} sur un {@link Socket} : le corps est envoyé à la demande.
 * {@link #hold} envoie le début d'un grand corps : l'écriture ne rend la main que si le serveur le
 * lit (contre-pression TCP), donc que l'import occupe la place (ordre du contrat : secret, clé,
 * taille, place, puis forme). Sans attente ni {@code 100 Continue}, que Tomcat envoie d'office.
 */
public final class ImportSocket implements AutoCloseable {
  private final Socket socket = new Socket();
  private final OutputStream out;
  private final InputStream in;

  /**
   * Ouvre la connexion et envoie la ligne de requête et les en-têtes.
   *
   * @param length {@code Content-Length}, ou négatif pour un corps {@code chunked}
   */
  public ImportSocket(int port, @Nullable String secret, @Nullable String key, long length) {
    try {
      socket.connect(new InetSocketAddress("localhost", port), 5_000);
      socket.setSoTimeout(150_000);
      out = socket.getOutputStream();
      in = socket.getInputStream();
      StringBuilder head = new StringBuilder("POST /internal/imports/trello HTTP/1.1\r\n");
      head.append("Host: localhost\r\nConnection: close\r\nContent-Type: application/json\r\n");
      if (secret != null) {
        head.append("X-Internal-Secret: ").append(secret).append("\r\n");
      }
      if (key != null) {
        head.append("Idempotency-Key: ").append(key).append("\r\n");
      }
      head.append(
          length < 0 ? "Transfer-Encoding: chunked\r\n" : "Content-Length: " + length + "\r\n");
      out.write(head.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private String line() throws IOException {
    ByteArrayOutputStream line = new ByteArrayOutputStream();
    int b;
    while ((b = in.read()) >= 0 && b != '\n') {
      line.write(b);
    }
    return line.toString(StandardCharsets.US_ASCII).strip();
  }

  /** Envoie les {@code length} premiers octets et exige que le serveur les lise. */
  public void hold(byte[] body, int length) {
    try {
      out.write(body, 0, length);
      out.flush();
    } catch (IOException e) {
      throw new AssertionError("le serveur n'a pas lu le corps de l'import (place non prise)", e);
    }
  }

  public void write(byte[] body, int from, int length) {
    try {
      out.write(body, from, length);
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Envoie tout le corps en blocs dans un fil à part (le serveur peut répondre avant la fin). */
  public void writeInBackground(byte[] body, boolean chunked) {
    Thread writer =
        new Thread(() -> {
          try {
            if (chunked) {
              out.write(
                  (Integer.toHexString(body.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
              out.write(body);
              out.write("\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            } else {
              out.write(body);
            }
            out.flush();
          } catch (IOException ignored) {
            // le serveur a répondu et fermé avant la fin de l'envoi
          }
        });
    writer.setDaemon(true);
    writer.start();
  }

  /** Statut final et reste de la réponse (en-têtes et corps). */
  public Answer answer() {
    try {
      String status = line();
      ByteArrayOutputStream rest = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      try {
        int n;
        while ((n = in.read(buffer)) >= 0) {
          rest.write(buffer, 0, n);
        }
      } catch (java.net.SocketException ignored) {
        // coupure après la réponse (corps non consommé par le serveur)
      }
      return new Answer(
          Integer.parseInt(status.split(" ")[1]), rest.toString(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void close() {
    try {
      socket.close();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Réponse finale ({@code rest} : en-têtes puis corps). */
  public record Answer(int status, String rest) {}
}

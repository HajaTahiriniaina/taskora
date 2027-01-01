package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.BoardCopyView;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CopyBoardQuery;
import com.taskora.board.domain.exception.BoardTooLargeToCopyException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Collections;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.FastByteArrayOutputStream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copie d'un tableau (board-service.yaml, {@code getBoardSnapshot}, B-ADR-19) : mêmes vues JSON et
 * même {@link JsonMapper} que {@code GET /api/boards/{id}} et {@code GET /api/cards/{id}}, donc
 * mêmes octets. Le corps entier est rendu avant le premier octet envoyé : son empreinte est
 * l'{@code ETag}.
 */
@RestController
public class BoardSnapshotController {
  private static final Logger LOG = LoggerFactory.getLogger(BoardSnapshotController.class);
  private static final int BLOCK = 64 * 1024;

  /**
   * Corps au plus : le double de la taille lue permise. L'échappement JSON ne la dépasse que pour
   * des textes faits de caractères de contrôle (six octets pour un).
   */
  private static final long MAX_BODY = 64L * 1024 * 1024;

  private final CopyBoardQuery copies;
  private final JsonMapper json;

  public BoardSnapshotController(CopyBoardQuery copies, JsonMapper json) {
    this.copies = copies;
    this.json = json;
  }

  @GetMapping("/api/boards/{id}/snapshot")
  public void snapshot(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      HttpServletRequest request,
      HttpServletResponse response) {
    copies.copy(
        me.id(),
        BoardController.board(id),
        copy -> {
          try {
            send(copy, request, response);
          } catch (IOException e) {
            // Le client est parti : Content-Length lui dit que le corps est incomplet.
            LOG.debug("Envoi d'une copie interrompu : {}", e.getClass().getName());
          }
        });
  }

  private void send(BoardCopyView copy, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    MessageDigest digest = sha256();
    FastByteArrayOutputStream body = new FastByteArrayOutputStream(BLOCK);
    Bounded bounded = new Bounded(body);
    try (JsonGenerator generator = json.createGenerator(new DigestOutputStream(bounded, digest))) {
      write(copy, generator);
    }
    if (bounded.exceeded()) {
      throw new BoardTooLargeToCopyException();
    }
    String etag =
        "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest()) + "\"";

    response.setHeader(HttpHeaders.ETAG, etag);
    response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache");
    response.addHeader(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION);
    if (IfNoneMatch.matches(
        Collections.list(request.getHeaders(HttpHeaders.IF_NONE_MATCH)), etag)) {
      response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
      return;
    }
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setContentLengthLong(body.size());
    body.writeTo(response.getOutputStream());
    response.flushBuffer();
  }

  /** Carte par carte : les objets JSON intermédiaires d'une seule carte sont en mémoire. */
  private static void write(BoardCopyView copy, JsonGenerator generator) {
    generator.writeStartObject();
    generator.writePOJOProperty("board", JsonViews.board(copy.board()));
    generator.writeArrayPropertyStart("cards");
    for (CardDetailView card : copy.cards()) {
      generator.writePOJO(CardJsonViews.detail(card));
    }
    generator.writeEndArray();
    generator.writeEndObject();
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Ne garde rien au-delà de {@link #MAX_BODY}. Le dépassement se lit après le rendu : Jackson
   * envelopperait une exception levée ici.
   */
  private static final class Bounded extends FilterOutputStream {
    private long size;

    Bounded(OutputStream out) {
      super(out);
    }

    boolean exceeded() {
      return size > MAX_BODY;
    }

    @Override
    public void write(int b) throws IOException {
      size++;
      if (!exceeded()) {
        out.write(b);
      }
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
      size += length;
      if (!exceeded()) {
        out.write(bytes, offset, length);
      }
    }
  }
}

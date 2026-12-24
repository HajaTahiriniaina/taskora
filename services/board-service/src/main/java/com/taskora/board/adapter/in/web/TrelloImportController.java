package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ApplyTrelloImportUseCase;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.TrelloImportCommand;
import jakarta.servlet.http.HttpServletRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/imports/trello} (I-ADR-10). Ordre : secret (chaîne de sécurité), clé
 * d'idempotence, taille annoncée, place d'import, puis seulement la lecture du corps.
 */
@RestController
public class TrelloImportController {
  static final long MAX_BODY = 64L * 1024 * 1024;
  static final long SLOT_WAIT_SECONDS = 90;

  private static final Pattern UUID_FORM =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  private final ApplyTrelloImportUseCase imports;

  /** Un seul import à la fois : borne la mémoire. */
  private final Semaphore slot = new Semaphore(1, true);

  public TrelloImportController(ApplyTrelloImportUseCase imports) {
    this.imports = imports;
  }

  /** Applique la commande : 201, ou 200 pour le rejeu d'une clé. */
  @PostMapping("/internal/imports/trello")
  public ResponseEntity<Map<String, Object>> apply(
      @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key,
      HttpServletRequest request)
      throws IOException {
    if (key == null || !UUID_FORM.matcher(key).matches()) {
      throw new ValidationException(DomainMessages.invalidField("Idempotency-Key"));
    }
    if (request.getContentLengthLong() > MAX_BODY) {
      return error(HttpStatus.CONTENT_TOO_LARGE, ErrorMessages.IMPORT_TOO_LARGE);
    }
    if (!acquire()) {
      return error(HttpStatus.SERVICE_UNAVAILABLE, ErrorMessages.IMPORT_BUSY);
    }
    try {
      return read(key, request.getInputStream());
    } finally {
      slot.release();
    }
  }

  private ResponseEntity<Map<String, Object>> read(String key, InputStream input)
      throws IOException {
    MessageDigest digest = sha256();
    BoundedInputStream bounded = new BoundedInputStream(input, MAX_BODY);
    InputStream body = new DigestInputStream(bounded, digest);
    TrelloImportCommand command;
    try {
      command = TrelloImportCommandReader.read(body);
      body.transferTo(OutputStream.nullOutputStream());
    } catch (ValidationException e) {
      if (bounded.exceeded) {
        return error(HttpStatus.CONTENT_TOO_LARGE, ErrorMessages.IMPORT_TOO_LARGE);
      }
      throw e;
    }
    ApplyTrelloImportUseCase.Result result =
        imports.apply(key, HexFormat.of().formatHex(digest.digest()), command);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("boardId", result.boardId());
    response.put("cardLinks", result.cardLinks());
    return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .contentType(MediaType.APPLICATION_JSON)
        .body(response);
  }

  private boolean acquire() {
    try {
      return slot.tryAcquire(SLOT_WAIT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("error", message));
  }

  /** Arrête la lecture au premier octet au-delà de la borne (corps sans {@code Content-Length}). */
  private static final class BoundedInputStream extends FilterInputStream {
    private long remaining;
    private boolean exceeded;

    BoundedInputStream(InputStream in, long max) {
      super(in);
      this.remaining = max;
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      if (b >= 0) {
        count(1);
      }
      return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int n = super.read(buffer, offset, length);
      if (n > 0) {
        count(n);
      }
      return n;
    }

    private void count(int n) throws IOException {
      remaining -= n;
      if (remaining < 0) {
        exceeded = true;
        throw new IOException("corps trop volumineux");
      }
    }
  }
}

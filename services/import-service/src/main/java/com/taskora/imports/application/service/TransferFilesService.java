package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.TransferFilesUseCase;
import com.taskora.imports.application.port.out.AttachmentImportPort;
import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.application.port.out.MonotonicClockPort;
import com.taskora.imports.application.port.out.TemporaryFilePort;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.application.port.out.TrelloImportFilePort;
import com.taskora.imports.application.tx.FileOutcomeTransactions;
import com.taskora.imports.domain.client.TrelloCheckException;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.file.AttachmentResult;
import com.taskora.imports.domain.file.PassResult;
import com.taskora.imports.domain.file.QueuedFile;
import com.taskora.imports.domain.trello.TrelloCredentials;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Passe de transfert (I-ADR-14) : place unique, puis prise du fichier, téléchargement, envoi et
 * écriture conditionnelle. Aucun appel réseau dans une transaction.
 */
public class TransferFilesService implements TransferFilesUseCase {
  private static final long MAX_FILE_BYTES = 100L * 1024 * 1024;
  private static final int BUSY_RETRY_AFTER = 5;
  private static final int UNAVAILABLE_RETRY_AFTER = 10;
  private static final String TOO_BIG = "Plus de 100 Mo";
  private static final String NOT_FOUND = "Introuvable sur Trello (supprimé ?)";
  private static final String NETWORK = "Téléchargement impossible (réseau)";
  private static final String STORAGE = "Copie impossible (stockage)";
  private static final String REJECTED =
      "Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.";
  private static final String FIRST_DELAY = "délai 1";
  private static final String SECOND_DELAY = "délai 2";
  private static final System.Logger LOG = System.getLogger(TransferFilesService.class.getName());

  private final TrelloImportFilePort files;
  private final FileClaimPort claims;
  private final FileOutcomeTransactions outcomes;
  private final TrelloClientPort trello;
  private final AttachmentImportPort attachments;
  private final TemporaryFilePort temporaryFiles;
  private final MonotonicClockPort clock;
  private final TransferLimits limits;

  /** Une seule place de téléchargement pour le service, équitable entre les tableaux. */
  private final Semaphore slot = new Semaphore(1, true);

  /**
   * Assemble la passe.
   *
   * @param files file
   * @param claims prises
   * @param outcomes écritures finales
   * @param trello client Trello
   * @param attachments client d'attachment-service
   * @param temporaryFiles fichiers temporaires
   * @param clock horloge monotone
   * @param limits durées et bornes
   */
  public TransferFilesService(
      TrelloImportFilePort files,
      FileClaimPort claims,
      FileOutcomeTransactions outcomes,
      TrelloClientPort trello,
      AttachmentImportPort attachments,
      TemporaryFilePort temporaryFiles,
      MonotonicClockPort clock,
      TransferLimits limits) {
    this.files = files;
    this.claims = claims;
    this.outcomes = outcomes;
    this.trello = trello;
    this.attachments = attachments;
    this.temporaryFiles = temporaryFiles;
    this.clock = clock;
    this.limits = limits;
  }

  /** État d'une passe. */
  private static final class Pass {
    private final long start;
    private final String owner = UUID.randomUUID().toString();
    private final List<PassResult.Transferred> transferred = new ArrayList<>();
    private final List<PassResult.Failed> errors = new ArrayList<>();
    private @Nullable Integer retryAfter;
    private long cursor;
    private int handled;

    Pass(long start) {
      this.start = start;
    }

    PassResult result() {
      return new PassResult(transferred, errors, retryAfter);
    }
  }

  @Override
  public PassResult transfer(long boardId, String key, String token) {
    TrelloCredentials.assertCredentials(key, token);
    TrelloCredentials credentials = new TrelloCredentials(key, token);
    Pass pass = new Pass(clock.nanoTime());
    claims.deleteExpired();
    boolean next = true;
    while (next
        && pass.handled < limits.maxFilesPerPass()
        && elapsed(pass).compareTo(limits.startBudget()) < 0) {
      next = nextFile(boardId, credentials, pass);
    }
    return pass.result();
  }

  private Duration elapsed(Pass pass) {
    return Duration.ofNanos(clock.nanoTime() - pass.start);
  }

  /** Vrai si la passe peut continuer. */
  private boolean nextFile(long boardId, TrelloCredentials credentials, Pass pass) {
    if (claims.nextFree(boardId, pass.cursor).isEmpty()) {
      // Rien de libre : s'il reste des fichiers en attente, une autre passe les tient.
      if (pass.handled == 0
          && claims.nextFree(boardId, 0).isEmpty()
          && files.counts(boardId).pending() > 0) {
        pass.retryAfter = BUSY_RETRY_AFTER;
      }
      return false;
    }
    if (!acquire(limits.startBudget().minus(elapsed(pass)))) {
      busy(pass);
      return false;
    }
    try {
      if (elapsed(pass).compareTo(limits.startBudget()) >= 0) {
        busy(pass);
        return false;
      }
      // Relu sous la place : une autre passe a pu avancer pendant l'attente.
      OptionalLong free = claims.nextFree(boardId, pass.cursor);
      if (free.isEmpty()) {
        return true;
      }
      long fileId = free.getAsLong();
      pass.cursor = fileId;
      try {
        Optional<QueuedFile> file = claims.claim(boardId, fileId, pass.owner);
        if (file.isEmpty()) {
          return true;
        }
        pass.handled++;
        return copy(file.get(), credentials, pass);
      } finally {
        claims.release(fileId, pass.owner);
      }
    } finally {
      slot.release();
    }
  }

  private static void busy(Pass pass) {
    if (pass.handled == 0) {
      pass.retryAfter = BUSY_RETRY_AFTER;
    }
  }

  private boolean acquire(Duration wait) {
    try {
      return slot.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private boolean copy(QueuedFile file, TrelloCredentials credentials, Pass pass) {
    long begun = clock.nanoTime();
    if (file.bytes() > MAX_FILE_BYTES) {
      return fail(file, TOO_BIG, pass, begun);
    }
    Duration startedAt = Duration.ofNanos(begun - pass.start);
    try (TemporaryFilePort.TemporaryFile temporary = temporaryFiles.create()) {
      TrelloResult downloaded = download(file, credentials, temporary, pass);
      return switch (downloaded) {
        case TrelloResult.Downloaded ignored -> send(file, temporary.path(), pass, begun);
        case TrelloResult.TooLarge ignored -> fail(file, TOO_BIG, pass, begun);
        case TrelloResult.NotFound ignored -> fail(file, NOT_FOUND, pass, begun);
        case TrelloResult.Refused refused ->
            fail(file, "Refusé par Trello (HTTP " + refused.status() + ")", pass, begun);
        case TrelloResult.NetworkError ignored -> fail(file, NETWORK, pass, begun);
        case TrelloResult.Checked ignored -> fail(file, NETWORK, pass, begun);
        case TrelloResult.TokenRejected ignored -> {
          log(file, "jeton refusé", begun);
          throw new TrelloCheckException(422, REJECTED);
        }
        case TrelloResult.RateLimited limited -> {
          log(file, "limité par Trello", begun);
          pass.retryAfter = limited.seconds();
          yield false;
        }
        case TrelloResult.Timeout ignored -> {
          if (startedAt.compareTo(limits.slowStartWindow()) < 0) {
            delay(file, pass, begun);
          } else {
            log(file, "échéance", begun);
          }
          yield false;
        }
      };
    }
  }

  private TrelloResult download(
      QueuedFile file,
      TrelloCredentials credentials,
      TemporaryFilePort.TemporaryFile temporary,
      Pass pass) {
    try (OutputStream sink = temporary.sink()) {
      return trello.download(
          credentials, file.url(), sink, limits.passDeadline().minus(elapsed(pass)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Q-T2-1 : deux délais notés, le troisième met le fichier en échec. */
  private void delay(QueuedFile file, Pass pass, long begun) {
    String previous = file.error();
    if (SECOND_DELAY.equals(previous)) {
      fail(file, NETWORK, pass, begun);
      return;
    }
    outcomes.delayed(
        file.boardId(),
        file.id(),
        pass.owner,
        FIRST_DELAY.equals(previous) ? SECOND_DELAY : FIRST_DELAY);
    log(file, "échéance comptée", begun);
  }

  private boolean send(QueuedFile file, Path content, Pass pass, long begun) {
    AttachmentResult result = attachments.send(file, content, limits.attachmentTimeout());
    return switch (result) {
      case AttachmentResult.Copied copied -> {
        if (outcomes.done(file.boardId(), file.id(), pass.owner, copied.attachmentId())) {
          pass.transferred.add(new PassResult.Transferred(file.name(), file.cardId()));
          log(file, "copié", begun);
        }
        yield true;
      }
      case AttachmentResult.Rejected ignored -> fail(file, STORAGE, pass, begun);
      case AttachmentResult.Unavailable ignored -> {
        log(file, "attachment indisponible", begun);
        pass.retryAfter = UNAVAILABLE_RETRY_AFTER;
        yield false;
      }
      case AttachmentResult.SecretRefused ignored ->
          throw new IllegalStateException("Secret refusé par attachment-service.");
    };
  }

  private boolean fail(QueuedFile file, String error, Pass pass, long begun) {
    if (outcomes.failed(file.boardId(), file.id(), pass.owner, error)) {
      pass.errors.add(new PassResult.Failed(file.name(), error));
      log(file, "en échec", begun);
    }
    return true;
  }

  /** Identifiants, résultat et durée seulement : ni nom, ni URL. */
  private void log(QueuedFile file, String result, long begun) {
    long millis = Duration.ofNanos(clock.nanoTime() - begun).toMillis();
    LOG.log(
        System.Logger.Level.INFO,
        "Transfert : tableau "
            + file.boardId()
            + ", fichier "
            + file.id()
            + ", "
            + result
            + ", "
            + millis
            + " ms.");
  }
}

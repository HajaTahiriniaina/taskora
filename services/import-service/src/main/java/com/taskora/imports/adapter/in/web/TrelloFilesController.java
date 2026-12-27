package com.taskora.imports.adapter.in.web;

import com.taskora.imports.adapter.in.web.security.AuthenticatedUser;
import com.taskora.imports.application.port.in.AbandonFilesUseCase;
import com.taskora.imports.application.port.in.AuthorizeTrelloFilesUseCase;
import com.taskora.imports.application.port.in.FileStatusQuery;
import com.taskora.imports.application.port.in.RetryFilesUseCase;
import com.taskora.imports.application.port.in.TransferFilesUseCase;
import com.taskora.imports.domain.file.PassResult;
import com.taskora.imports.domain.file.QueueState;
import com.taskora.imports.domain.file.TrelloFilesRefusedException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Routes {@code trello-files} : jeton (filtre), tableau, accès, puis corps pour {@code transfer}
 * seul.
 */
@RestController
public class TrelloFilesController {
  private static final String BASE = "/api/boards/{id}/trello-files";

  private final AuthorizeTrelloFilesUseCase access;
  private final FileStatusQuery status;
  private final TransferFilesUseCase transfer;
  private final RetryFilesUseCase retry;
  private final AbandonFilesUseCase abandon;

  /**
   * Crée le contrôleur.
   *
   * @param access droits
   * @param status état
   * @param transfer passe de transfert
   * @param retry remise en attente
   * @param abandon « laisser sur Trello »
   */
  public TrelloFilesController(
      AuthorizeTrelloFilesUseCase access,
      FileStatusQuery status,
      TransferFilesUseCase transfer,
      RetryFilesUseCase retry,
      AbandonFilesUseCase abandon) {
    this.access = access;
    this.status = status;
    this.transfer = transfer;
    this.retry = retry;
    this.abandon = abandon;
  }

  /**
   * État de la file.
   *
   * @param id tableau
   * @param me appelant
   * @return état
   */
  @GetMapping(BASE)
  public Map<String, @Nullable Object> get(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    return state(authorized(id, me));
  }

  /**
   * Une passe de transfert.
   *
   * @param id tableau
   * @param me appelant
   * @param request corps {@code {key, token}}
   * @return état et résultat de la passe
   */
  @PostMapping(BASE + "/transfer")
  public Map<String, @Nullable Object> transfer(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me, InputStream request) {
    long boardId = authorized(id, me);
    Map<?, ?> fields = TrelloCheckController.fields(request);
    PassResult pass =
        transfer.transfer(
            boardId,
            TrelloCheckController.field(fields, "key"),
            TrelloCheckController.field(fields, "token"));
    Map<String, @Nullable Object> out = state(boardId);
    out.put("transferred", pass.transferred());
    out.put("errors", pass.errors());
    out.put("retryAfter", pass.retryAfter());
    return out;
  }

  /**
   * Remet les échecs en attente ; le corps n'est jamais lu.
   *
   * @param id tableau
   * @param me appelant
   * @return état
   */
  @PostMapping(BASE + "/retry")
  public Map<String, @Nullable Object> retry(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    long boardId = authorized(id, me);
    retry.retry(boardId);
    return state(boardId);
  }

  /**
   * Laisse sur Trello les fichiers non copiés ; le corps n'est jamais lu.
   *
   * @param id tableau
   * @param me appelant
   * @return état
   */
  @DeleteMapping(BASE)
  public Map<String, @Nullable Object> abandon(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    long boardId = authorized(id, me);
    abandon.abandon(boardId);
    return state(boardId);
  }

  /** Identifiant {@code INT}, puis accès. */
  private long authorized(String id, AuthenticatedUser me) {
    long boardId;
    try {
      boardId = Integer.parseInt(id);
    } catch (NumberFormatException e) {
      throw TrelloFilesRefusedException.notFound();
    }
    access.authorize(boardId, me.id());
    return boardId;
  }

  private Map<String, @Nullable Object> state(long boardId) {
    QueueState state = status.state(boardId);
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("pending", state.counts().pending());
    out.put("done", state.counts().done());
    out.put("failed", state.counts().failed());
    out.put("total", state.counts().total());
    out.put("pendingBytes", state.counts().pendingBytes());
    out.put("failures", state.failures());
    return out;
  }
}

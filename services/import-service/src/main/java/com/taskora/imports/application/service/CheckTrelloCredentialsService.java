package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.client.TrelloCheckException;
import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;

/** Contrôle de forme, puis {@code check} ; 401 → 422, panne → 502 (EI7). */
public class CheckTrelloCredentialsService implements CheckTrelloCredentialsUseCase {
  private static final String REJECTED =
      "Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.";
  private static final String UNAVAILABLE = "Trello ne répond pas correctement";
  private static final String RETRY = ". Réessayez plus tard.";

  private final TrelloClientPort client;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param client client Trello
   */
  public CheckTrelloCredentialsService(TrelloClientPort client) {
    this.client = client;
  }

  @Override
  public TrelloAccount check(String key, String token) {
    TrelloCredentials.assertCredentials(key, token);
    TrelloResult result = client.check(new TrelloCredentials(key, token));
    if (result instanceof TrelloResult.Checked checked) {
      return checked.account();
    }
    if (result instanceof TrelloResult.TokenRejected) {
      throw new TrelloCheckException(422, REJECTED);
    }
    if (result instanceof TrelloResult.Refused refused) {
      throw unavailable(refused.status());
    }
    if (result instanceof TrelloResult.NotFound) {
      throw unavailable(404);
    }
    if (result instanceof TrelloResult.RateLimited) {
      throw unavailable(429);
    }
    throw new TrelloCheckException(502, UNAVAILABLE + RETRY);
  }

  private static TrelloCheckException unavailable(int status) {
    return new TrelloCheckException(502, UNAVAILABLE + " (HTTP " + status + ")" + RETRY);
  }
}

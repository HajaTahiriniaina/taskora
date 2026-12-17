package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import com.taskora.imports.application.port.out.TrelloClientPort;
import com.taskora.imports.domain.client.TrelloAccount;

/** Contrôle de forme, puis {@code check} ; 401 → 422, panne → 502 (EI7). */
public class CheckTrelloCredentialsService implements CheckTrelloCredentialsUseCase {
  /**
   * Assemble le cas d'utilisation.
   *
   * @param client client Trello
   */
  public CheckTrelloCredentialsService(TrelloClientPort client) {}

  @Override
  public TrelloAccount check(String key, String token) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}

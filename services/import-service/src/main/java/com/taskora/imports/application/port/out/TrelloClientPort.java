package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.client.TrelloResult;
import com.taskora.imports.domain.trello.TrelloCredentials;
import java.io.OutputStream;
import java.time.Duration;

/** Client Trello (I-ADR-4) : jamais d'exception pour un échec attendu, un résultat typé. */
public interface TrelloClientPort {
  /**
   * {@code GET https://api.trello.com/1/members/me?fields=fullName,username}.
   *
   * @param credentials identifiants (non conservés)
   * @return {@code Checked} ou un échec typé
   */
  TrelloResult check(TrelloCredentials credentials);

  /**
   * Télécharge un fichier dans {@code sink} (jamais en mémoire) ; plus de 100 Mio : coupure.
   *
   * @param credentials identifiants (non conservés)
   * @param url URL du fichier (motif {@code FILE_URL}, contrôlé avant toute connexion)
   * @param sink destination
   * @param deadline temps restant de la passe
   * @return {@code Downloaded} ou un échec typé
   */
  TrelloResult download(
      TrelloCredentials credentials, String url, OutputStream sink, Duration deadline);
}

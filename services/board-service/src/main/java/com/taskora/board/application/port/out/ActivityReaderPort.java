package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.ActivityView;
import com.taskora.board.domain.model.CardId;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** Lecture de l'historique d'une carte (B-ADR-8 : nombre de requêtes constant). */
public interface ActivityReaderPort {

  /**
   * Curseur de pagination : une entrée existante de la carte.
   *
   * @param createdAt instant d'écriture (heure murale lue)
   * @param id identifiant
   */
  record Cursor(LocalDateTime createdAt, int id) {}

  /**
   * Entrée de la même carte servant de curseur.
   *
   * @param id identifiant demandé
   * @param card carte
   * @return curseur, ou vide si l'entrée n'existe pas, est d'une autre carte ou si {@code id} est
   *     nul ou négatif (première page)
   */
  Optional<Cursor> cursor(long id, CardId card);

  /**
   * Entrées de la carte, de la plus récente à la plus ancienne ({@code createdAt} puis {@code id}
   * décroissants), acteurs compris.
   *
   * @param card carte
   * @param after reprise après ce curseur, ou vide pour la première page
   * @param limit nombre d'entrées au plus
   * @return entrées
   */
  List<ActivityView> page(CardId card, Optional<Cursor> after, int limit);
}

package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.CardActivityDiff;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Historique des cartes ({@code taskora.activity}), écrit <b>dans la transaction courante</b> du
 * cas d'utilisation (B-ADR-14 point 6) : {@code created_at} en heure de Paris, {@code data} en
 * encodage PHP ({@code []} sans donnée), {@code external_actor} {@code NULL}.
 */
public interface ActivityWriterPort {

  /**
   * Écrit une entrée.
   *
   * @param card carte
   * @param actor acteur
   * @param type type ({@code renamed}, {@code moved}, {@code archived}…)
   * @param data données dans l'ordre d'écriture ; vide = entrée sans donnée
   */
  void write(CardId card, @Nullable UserId actor, String type, Map<String, @Nullable Object> data);

  /**
   * Écrit une entrée d'historique à une date imposée (R4 : même date que le commentaire et ses
   * pièces jointes, T4).
   *
   * @param card carte
   * @param actor auteur, ou {@code null}
   * @param type type d'entrée
   * @param data données (encodées par {@code PhpJsonEncoder})
   * @param at heure murale de Paris
   */
  default void write(
      CardId card,
      @Nullable UserId actor,
      String type,
      Map<String, @Nullable Object> data,
      LocalDateTime at) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Écrit les entrées d'un différentiel, dans l'ordre.
   *
   * @param card carte
   * @param actor acteur
   * @param entries entrées de {@link CardActivityDiff#diff}
   */
  default void writeAll(CardId card, @Nullable UserId actor, List<CardActivityDiff.Entry> entries) {
    for (CardActivityDiff.Entry entry : entries) {
      write(card, actor, entry.type(), entry.data());
    }
  }
}

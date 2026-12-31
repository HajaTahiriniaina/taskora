package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StoredObject;
import com.taskora.attachment.domain.model.KeyPattern;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

/**
 * Fichiers du stockage candidats à la recherche d'orphelins (SC-ATTACH-070) : clés conformes à
 * {@link KeyPattern}, sous le préfixe de cette installation, plus vieilles que {@link #MIN_AGE}. Un
 * fichier récent peut appartenir à un brouillon : il n'est jamais listé.
 */
public final class ListStoredFilesService {
  /** Âge au-delà duquel un fichier n'est plus tenu pour celui d'un brouillon. */
  static final Duration MIN_AGE = Duration.ofDays(7);

  private final ObjectStoragePort storage;
  private final Clock clock;

  /**
   * Nombres d'objets rencontrés.
   *
   * @param listed clés rendues
   * @param recent clés conformes mais trop récentes, ou sans date
   * @param foreign objets hors motif (autre installation, sauvegarde…)
   */
  public record Counts(int listed, int recent, int foreign) {}

  /**
   * Crée le service.
   *
   * @param storage stockage
   * @param clock horloge
   */
  public ListStoredFilesService(ObjectStoragePort storage, Clock clock) {
    this.storage = storage;
    this.clock = clock;
  }

  /**
   * Parcourt le stockage sans rien écrire.
   *
   * @param out reçoit chaque clé retenue
   * @return nombres d'objets
   */
  public Counts list(Consumer<String> out) {
    Instant limit = clock.instant().minus(MIN_AGE);
    Tally tally = new Tally();
    storage.list(object -> tally.add(object, limit, out));
    return new Counts(tally.listed, tally.recent, tally.foreign);
  }

  /** Compteurs d'un parcours. */
  private static final class Tally {
    private int listed;
    private int recent;
    private int foreign;

    void add(StoredObject object, Instant limit, Consumer<String> out) {
      if (!KeyPattern.matches(object.path())) {
        foreign++;
        return;
      }
      Instant date = object.lastModified();
      if (date == null || !date.isBefore(limit)) {
        recent++;
        return;
      }
      listed++;
      out.accept(object.path());
    }
  }
}

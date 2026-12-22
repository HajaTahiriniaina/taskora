package com.taskora.imports.support;

import com.taskora.imports.domain.model.KnownUser;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/** Constantes et jeux d'entrée communs aux tests d'analyseur. */
public final class Fixtures {
  /** Fuseau historique (LEGACY_ZONE). */
  public static final ZoneId PARIS = ZoneId.of("Europe/Paris");

  /**
   * « Maintenant » des tests : l'oracle écrit « &lt;now&gt; » pour les valeurs dérivées de
   * l'horloge.
   */
  public static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

  /** Importateur de l'oracle. */
  public static final long OWNER = 1;

  public static final String NOT_AN_EXPORT =
      "Ce fichier n'est pas un export JSON de tableau Trello.";

  private Fixtures() {}

  /**
   * Utilisateurs rapprochables comme la requête d'I-ADR-2 : l'importateur d'abord, puis ceux qui
   * partagent au moins un tableau avec lui (tableaux à la corbeille compris), par id croissant.
   */
  public static List<KnownUser> knownUsers() {
    JsonNode cases = PhpOracle.cases();
    TreeMap<Long, String> names = new TreeMap<>();
    for (JsonNode u : cases.get("users")) {
      names.put(u.get("id").asLong(), u.get("name").asString());
    }
    TreeMap<Long, Boolean> sharing = new TreeMap<>();
    for (JsonNode b : cases.get("boards")) {
      boolean owned = false;
      for (JsonNode m : b.get("members")) {
        owned |= m.asLong() == OWNER;
      }
      if (owned) {
        b.get("members").forEach(m -> sharing.put(m.asLong(), true));
      }
    }
    List<KnownUser> out = new ArrayList<>();
    out.add(new KnownUser(OWNER, names.get(OWNER)));
    sharing.keySet().stream()
        .filter(id -> id != OWNER)
        .sorted(Comparator.naturalOrder())
        .forEach(id -> out.add(new KnownUser(id, names.get(id))));
    return out;
  }
}

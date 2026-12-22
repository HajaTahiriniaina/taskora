package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.model.KnownUser;
import java.util.List;

/** Utilisateurs rapprochables (I-ADR-2, requête IF11, ID1). */
public interface KnownUsersPort {
  /**
   * L'importateur en tête, puis les personnes qui partagent un tableau avec lui, par id croissant.
   *
   * @param ownerId importateur
   * @return liste ordonnée
   */
  List<KnownUser> knownUsers(long ownerId);
}

package com.taskora.imports.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.support.ImportContextTestBase;
import com.taskora.imports.support.ImportDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-IMPORT-005 (important), SC-IMPORT-033 — rapprochement des membres (IF11, I-ADR-2, ID1) :
 * l'importateur en tête, puis les personnes qui partagent au moins un tableau avec lui (corbeille
 * comprise, EI9), par id croissant ; un homonyme sans tableau commun n'apparaît jamais.
 */
class KnownUsersAdapterIT extends ImportContextTestBase {
  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  @Autowired KnownUsersPort port;

  @BeforeAll
  static void fixture() {
    ImportDatabase.container();
    ImportDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.`user` WHERE email LIKE '%@known-it.exemple.test'",
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at) VALUES"
                + " (9301, 'alice@known-it.exemple.test', 'Alice Martin', 'h', '#6366f1', '[]', '2026-12-01 10:00:00'),"
                + " (9302, 'elodie@known-it.exemple.test', 'Élodie Durand', 'h', '#6366f1', '[]', '2026-12-01 10:00:00'),"
                + " (9303, 'bob3@known-it.exemple.test', 'Bob Lemoine', 'h', '#6366f1', '[]', '2026-12-01 10:00:00'),"
                + " (9304, 'bob4@known-it.exemple.test', 'Bob Lemoine', 'h', '#6366f1', '[]', '2026-12-01 10:00:00'),"
                + " (9305, 'zoe@known-it.exemple.test', 'Zoë Nobody', 'h', '#6366f1', '[]', '2026-12-01 10:00:00'),"
                + " (9306, 'chloe@known-it.exemple.test', 'Chloé Trash', 'h', '#6366f1', '[]', '2026-12-01 10:00:00')",
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id, deleted_at) VALUES"
                + " (9301, 'Équipe', 'ocean', '2026-12-01 10:00:00', 9301, NULL),"
                + " (9302, 'Corbeille', 'ocean', '2026-12-01 10:00:00', 9301, '2026-12-02 10:00:00'),"
                + " (9303, 'Autre', 'ocean', '2026-12-01 10:00:00', 9305, NULL)",
            "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id) VALUES"
                + " ('owner', 0, '2026-12-01 10:00:00', 9301, 9301), ('member', 0, '2026-12-01 10:00:00', 9301, 9302),"
                + " ('member', 0, '2026-12-01 10:00:00', 9301, 9304), ('member', 0, '2026-12-01 10:00:00', 9301, 9303),"
                + " ('owner', 0, '2026-12-01 10:00:00', 9302, 9301), ('member', 0, '2026-12-01 10:00:00', 9302, 9306),"
                + " ('owner', 0, '2026-12-01 10:00:00', 9303, 9305)"));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-005 importateur en tête, partenaires de tableau par id croissant, corbeille comprise")
  void knownUsers() {
    assertThat(port.knownUsers(9301))
        .containsExactly(
            new KnownUser(9301, "Alice Martin"),
            new KnownUser(9302, "Élodie Durand"),
            new KnownUser(9303, "Bob Lemoine"),
            new KnownUser(9304, "Bob Lemoine"),
            new KnownUser(9306, "Chloé Trash"));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-005 un utilisateur sans tableau partagé ne voit que lui-même (pas de fuite d'annuaire)")
  void noDirectoryLeak() {
    assertThat(port.knownUsers(9305)).containsExactly(new KnownUser(9305, "Zoë Nobody"));
  }
}

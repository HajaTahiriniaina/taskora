package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-MOB-032 — {@code ETag} et {@code If-None-Match} de la copie : 304 sans corps tant que rien n'a
 * changé, autre {@code ETag} et 200 dès qu'un octet change.
 */
class BoardSnapshotEtagIT extends T2ApiTestBase {
  private static final String PATH = "/api/boards/" + T2Fixture.BOARD + "/snapshot";

  private String etag() {
    Response r = get(member(), PATH);
    assertStatus(r, 200);
    return r.getHeader("ETag");
  }

  private Response conditional(String... ifNoneMatch) {
    RequestSpecification spec = api(member());
    for (String value : ifNoneMatch) {
      spec = spec.header("If-None-Match", value);
    }
    return spec.get(PATH);
  }

  private static void assertNotModified(Response r, String etag) {
    assertThat(r.statusCode()).isEqualTo(304);
    assertThat(r.asByteArray()).isEmpty();
    assertThat(r.getHeader("ETag")).isEqualTo(etag);
    assertThat(r.getHeaders().getValues("Cache-Control")).containsExactly("private, no-cache");
    assertThat(String.join(",", r.getHeaders().getValues("Vary"))).contains("Authorization");
    assertThat(r.getHeader("Content-Type")).isNull();
  }

  @ParameterizedTest(name = "If-None-Match: {0}")
  @ValueSource(
      strings = {
        "{etag}",
        "W/{etag}",
        "\"autre\", {etag}",
        "\"autre\",W/{etag}",
        "\"avec, virgule\" , W/{etag} , \"fin\"",
        "*",
        " * "
      })
  @DisplayName("SC-MOB-032 — rien n'a changé : 304 sans corps (fort, faible, liste, *)")
  void notModified(String header) {
    String etag = etag();

    assertNotModified(conditional(header.replace("{etag}", etag)), etag);
    assertThat(etag()).as("ETag stable").isEqualTo(etag);
  }

  @Test
  @DisplayName("SC-MOB-032 — plusieurs lignes If-None-Match forment une seule liste")
  void severalHeaderLines() {
    String etag = etag();

    assertNotModified(conditional("\"autre\"", "W/" + etag), etag);
  }

  @ParameterizedTest(name = "If-None-Match: {0}")
  @ValueSource(
      strings = {
        "\"autre\"",
        "W/\"autre\"",
        "{nu}",
        "w/{etag}",
        "\"x{nu}\"",
        "\"{nu}",
        "\"*\"",
        "",
        "\"a\", \"b\""
      })
  @DisplayName("SC-MOB-032 — autre ETag ou valeur mal formée : 200 complet")
  void otherOrMalformed(String header) {
    String etag = etag();
    String bare = etag.substring(1, etag.length() - 1);

    Response r = conditional(header.replace("{etag}", etag).replace("{nu}", bare));

    assertStatus(r, 200);
    assertThat(r.getHeader("ETag")).isEqualTo(etag);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "titre de carte|UPDATE card SET title = 'Autre' WHERE id = 4040",
        "ordre des cartes|UPDATE card SET position = 1 - position WHERE id IN (3001, 3002)",
        "échéance|UPDATE card SET due_date = '2027-01-01 08:00:00' WHERE id = 3001",
        "couverture|UPDATE card SET cover_attachment_id = 5002 WHERE id = 3001",
        "carte supprimée|DELETE FROM card WHERE id = 4040",
        "commentaire modifié|UPDATE comment SET content = '<p>Premier</p>' WHERE id = 6001",
        "commentaire supprimé|DELETE FROM comment WHERE id = 6002",
        "checklist cochée|UPDATE checklist_item SET done = 1 WHERE id = 6105",
        "élément supprimé|DELETE FROM checklist_item WHERE id = 6105",
        "étiquette renommée|UPDATE label SET name = 'Très urgent' WHERE id = 2401",
        "étiquette retirée d'une carte|DELETE FROM card_label WHERE card_id = 3010",
        "étiquette supprimée|DELETE FROM label WHERE id = 2402",
        "champ renommé|UPDATE custom_field SET name = 'Compte' WHERE id = 2301",
        "valeur de champ|UPDATE custom_field_value SET value = '9' WHERE id = 2509",
        "champ supprimé|DELETE FROM custom_field WHERE id = 2303",
        "rôle d'un membre|UPDATE board_member SET role = 'admin' WHERE id = 2004",
        "membre retiré|DELETE FROM board_member WHERE id = 2004",
        "assigné retiré|DELETE FROM card_assignee WHERE card_id = 3013",
        "pièce jointe renommée|UPDATE attachment SET name = 'plan.jpg' WHERE id = 5002",
        "miniature prête|UPDATE attachment SET thumb_key = 't2/thumb/s.webp' WHERE id = 5002",
        "pièce jointe supprimée|DELETE FROM attachment WHERE id = 5003",
        "nom d'un auteur|UPDATE `user` SET name = 'Carla Renommée' WHERE id = 3",
        "auteur importé|UPDATE comment SET external_author = 'Camille' WHERE id = 6003",
        "titre du tableau|UPDATE board SET title = 'Autre tableau' WHERE id = 2101",
        "titre d'une liste vide|UPDATE board_list SET title = 'Fini' WHERE id = 2203",
        "liste archivée|UPDATE board_list SET archived_at = '2026-11-27 10:00:00' WHERE id = 2203",
        "favori du lecteur|UPDATE board_member SET favorite = 1 WHERE id = 2003",
        "invitation|INSERT INTO invitation (id, email, created_at, board_id, invited_by_id) VALUES (2999, 'z@exemple.test', '2026-11-27 10:00:00', 2101, 1)"
      })
  @DisplayName("SC-MOB-032 — un changement ou une disparition : 200 et un autre ETag")
  void anyChangeGivesAnotherEtag(String what, String sql) {
    String before = etag();

    BoardDatabase.rootExecute(List.of("USE taskora", sql));
    Response r = conditional(before, "W/" + before);

    assertStatus(r, 200);
    assertThat(r.getHeader("ETag")).as(what).isNotEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "favori d'un autre membre|UPDATE board_member SET favorite = 1 WHERE id = 2001",
        "carte archivée renommée|UPDATE card SET title = 'Autre' WHERE id = 3006",
        "autre tableau|UPDATE card SET title = 'Autre' WHERE id = 3101"
      })
  @DisplayName("SC-MOB-032 — un changement hors de la copie garde le 304")
  void changeOutsideTheCopy(String what, String sql) {
    String etag = etag();

    BoardDatabase.rootExecute(List.of("USE taskora", sql));

    assertNotModified(conditional(etag), etag);
  }
}

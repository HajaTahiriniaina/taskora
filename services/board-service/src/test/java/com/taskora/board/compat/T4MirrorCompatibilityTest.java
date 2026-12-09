package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T4Compat.Side;
import com.taskora.board.compat.T4Compat.Upload;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * SC-COMMENT-001 à 010, 015, 020, SC-ACTIVITY-008 (T4) — miroir des 2 opérations T4 : mêmes
 * requêtes contre Symfony et board-service sur la MÊME base, statut et JSON identiques (ids,
 * horodatages et clés de stockage des jumeaux normalisés) ; fichiers par de VRAIS téléversements
 * ({@code POST /api/uploads} de Symfony : les deux amonts inspectent le même stockage) ;
 * notifications {@code card_comment} comparées comme un ENSEMBLE (Symfony n'a pas d'ordre déterminé
 * des destinataires, ordre de travail T4 §1.4 point 9).
 *
 * <p>Divergences voulues EXCLUES ({@link #T4_INTENTIONAL_DIVERGENCES}, ordre de travail T4 §1.6) :
 * aucune n'est jouée ici — pas de suppression par un membre non auteur (E2), pas d'identifiant non
 * numérique (E12), pas de corps non objet (U13), pas de {@code content} non chaîne (E22), pas de
 * stockage en panne (U10), pas de course sur une clé, pas de clé à la casse près, pas de nom de
 * plus de 255 points de code, de type de plus de 120 ni de taille au-delà de INT (les 500 de
 * Symfony sont prouvés par les IT de board-service).
 *
 * <p>Joué avec {@code -Dcompat.t4.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
public class T4MirrorCompatibilityTest {

  /** Opérations T4 couvertes par le miroir (vérifié par MirrorScopeTest contre le contrat). */
  public static final Set<String> T4_MIRRORED_OPERATIONS = Set.of("addComment", "deleteComment");

  /**
   * Divergences voulues de T4 (ordre de travail T4 §1.6, B-ADR-16), sur les routes T4 seulement :
   * clé → référence. Celles de T1, T2 et T3 restent dans leurs constantes, inchangées. Aucune clé
   * H2-T4 : sur le corpus de l'oracle, la mention en texte suit {@code mb_stripos} (aucun écart
   * listé au 08/12/2026).
   */
  public static final Map<String, String> T4_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // E2 corrigé : suppression par un membre ni auteur ni gestionnaire → 403 (Symfony : 400)
          Map.entry("E2-T4-suppression-refusee", "E2"),
          // E12 : identifiant de chemin non numérique → 404 Ressource introuvable.
          Map.entry("E12-T4-id-non-numerique", "E12"),
          // U13 : corps JSON valide qui n'est pas un objet → 400 JSON invalide.
          Map.entry("U13-T4-corps-non-objet", "U13"),
          // E22 : content présent, non null et non chaîne → 400 (Symfony : transtypé)
          Map.entry("E22-T4-content", "E22"),
          // U10 : inspection impossible → 503 (Symfony : 500 sur une erreur S3,
          // S3FileStorage.php l. 49-59)
          Map.entry("U10-T4-stockage-indisponible", "U10"),
          // §1.4 point 6 : deux commentaires simultanés, même clé nouvelle → reprise, jamais 500
          Map.entry("COURSE-T4-storage-key", "SYMFONY-500-EN-NON-5XX"),
          // §1.4 point 6 : clé égale à une clé connue (ou du même commentaire) selon la collation
          // → ignorée (Symfony : 500 sur l'index unique) ; oracle fil-026, fil-027
          Map.entry("CASSE-DE-CLE-T4", "SYMFONY-500-EN-NON-5XX"),
          // H1-T4 : nom > 255 et type > 120 tronqués (constat de l'oracle : l'entité Attachment
          // de Symfony tronque aussi, fil-015 et fil-033, parité) ; taille > INT ignorée
          // (Symfony : 500 sur attachment.size), oracle fil-033
          Map.entry("H1-T4-nom-type-taille", "H1-T4"));

  static Account alice;
  static Account bob;
  static Account carol;
  static Account outsider;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Miroir T4");
    bob = CompatStack.register("Bob Miroir T4");
    carol = CompatStack.register("Carol Miroir T4");
    outsider = CompatStack.register("Olivier Miroir T4");
  }

  // ------------------------------------------------------------------ appels

  private static Response post(Side s, Account who, String path, String body) {
    return send(s.base(), who, "POST", path, body);
  }

  private static Response delete(Side s, Account who, String path) {
    return send(s.base(), who, "DELETE", path, null);
  }

  private static Response get(Account who, String path) {
    return send(SYMFONY, who, "GET", path, null);
  }

  private static int id(Response created) {
    assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    return json(created).get("id").asInt();
  }

  // ------------------------------------------------------------------ addComment

  @Test
  @DisplayName(
      "SC-COMMENT-001 / 002 / 003 / 005 — commentaires (HTML, texte, Markdown, mentions par puce et texte, refus obligatoire et vide), fiche et historique : jumeaux identiques")
  void addCommentTwins() {
    assertThat(
            T4Compat.twin(
                "Jumeau commentaires T4",
                alice,
                bob,
                (s, r) -> {
                  T2Compat.addMember(alice, s.board(), carol);
                  String c = "/api/cards/" + s.card() + "/comments";
                  r.record(
                      "HTML",
                      post(
                          s,
                          alice,
                          c,
                          T4Compat.content(
                              "<p>t4-secret-<strong>gras</strong> et <em>é</em></p>")));
                  r.record(
                      "texte",
                      post(s, bob, c, T4Compat.content("  t4-secret-texte <b>brut</b>  ")));
                  r.record(
                      "Markdown", post(s, bob, c, T4Compat.content("**t4-secret-md**\n- a\n- b")));
                  r.record(
                      "mentions",
                      post(
                          s,
                          alice,
                          c,
                          T4Compat.content(
                              "<p><span data-type=\"mention\" data-id=\""
                                  + carol.id()
                                  + "\">@Carol Miroir T4</span> et @Bob Miroir T4</p>")));
                  r.record("U+00A0", post(s, alice, c, T4Compat.content(" ")));
                  r.record(
                      "XSS",
                      post(
                          s,
                          alice,
                          c,
                          T4Compat.content(
                              "<p>x<script>alert(1)</script><a href=\"javascript:x\">l</a></p>")));
                  r.record("absent", post(s, alice, c, "{}"));
                  r.record("null", post(s, alice, c, "{\"content\":null}"));
                  r.record("blanc", post(s, alice, c, T4Compat.content(" \t\n")));
                  r.record("vide après nettoyage", post(s, alice, c, T4Compat.content("<p></p>")));
                  r.record("JSON invalide", post(s, alice, c, "{"));
                  r.record("corps vide", post(s, alice, c, null));
                  r.record("fiche", get(alice, "/api/cards/" + s.card()));
                  r.record("historique", get(alice, "/api/cards/" + s.card() + "/activity"));
                }))
        .extracting(Side::base)
        .containsExactly(SYMFONY, BOARD);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-007 / SC-ACTIVITY-008 — fichiers réellement téléversés : 1 sur 3 (nouveau, déjà joint, absent du stockage), image et lien, noms (📎, alt), fiche et historique (attachment {name}) identiques")
  void filesTwins() {
    assertThat(
            T4Compat.twin(
                "Jumeau fichiers T4",
                alice,
                bob,
                (s, r) -> {
                  String c = "/api/cards/" + s.card() + "/comments";
                  Upload png = r.keep(T4Compat.uploadPng(alice, "capture-été.png"));
                  Upload pdf = r.keep(T4Compat.uploadPdf(alice, "rapport final.pdf"));
                  Upload later = r.keep(T4Compat.uploadPdf(alice, "plus-tard.pdf"));
                  String absent = "/uploads/2026/12/00000000000000000000000000000000/absent.pdf";
                  r.record(
                      "deux fichiers",
                      post(
                          s,
                          alice,
                          c,
                          T4Compat.content(
                              "<p>t4-secret-pj <img src=\""
                                  + png.url()
                                  + "\" alt=\"Écran\"><a href=\""
                                  + pdf.url()
                                  + "\">📎 rapport final.pdf</a> <a href=\""
                                  + absent
                                  + "\">absent</a></p>")));
                  r.record(
                      "déjà joint + nouveau",
                      post(
                          s,
                          bob,
                          c,
                          T4Compat.content(
                              "<p><a href=\""
                                  + pdf.url()
                                  + "\">encore</a><a href=\"https://autre.exemple.test"
                                  + later.url()
                                  + "?x=1\">ailleurs</a></p>")));
                  r.record(
                      "texte non HTML avec image",
                      post(s, bob, c, T4Compat.content("vu <img src=\"" + png.url() + "\">")));
                  r.record("fiche", get(alice, "/api/cards/" + s.card()));
                  r.record("historique", get(alice, "/api/cards/" + s.card() + "/activity"));
                }))
        .extracting(Side::base)
        .containsExactly(SYMFONY, BOARD);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — carte archivée commentable ; carte dans la corbeille, non-membre, inexistant : mêmes 404 des deux côtés")
  void accessTwins() {
    assertThat(
            T4Compat.twin(
                "Jumeau accès T4",
                alice,
                bob,
                (s, r) -> {
                  String c = "/api/cards/" + s.card() + "/comments";
                  int comment =
                      id(r.record("commenter", post(s, alice, c, T4Compat.content("<p>a</p>"))));
                  r.record("non-membre", post(s, outsider, c, T4Compat.content("<p>x</p>")));
                  r.record(
                      "inexistant",
                      post(s, alice, "/api/cards/88888888/comments", T4Compat.content("<p>x</p>")));
                  r.record("supprimer non-membre", delete(s, outsider, "/api/comments/" + comment));
                  r.record("supprimer inexistant", delete(s, alice, "/api/comments/88888888"));
                  r.record(
                      "archiver",
                      send(SYMFONY, alice, "POST", "/api/cards/" + s.card() + "/archive", null));
                  r.record(
                      "commenter archivée", post(s, bob, c, T4Compat.content("<p>archivée</p>")));
                  r.record(
                      "corbeille", send(SYMFONY, alice, "DELETE", "/api/cards/" + s.card(), null));
                  r.record(
                      "commenter dans la corbeille", post(s, bob, c, T4Compat.content("<p>x</p>")));
                  r.record(
                      "supprimer dans la corbeille", delete(s, alice, "/api/comments/" + comment));
                }))
        .extracting(Side::base)
        .containsExactly(SYMFONY, BOARD);
  }

  // ------------------------------------------------------------------ deleteComment

  @Test
  @DisplayName(
      "SC-COMMENT-008 / 009 — suppression par l'auteur, par l'owner, deux fois ; cascade des pièces jointes du commentaire ; fiche et historique identiques")
  void deleteTwins() {
    assertThat(
            T4Compat.twin(
                "Jumeau suppressions T4",
                alice,
                bob,
                (s, r) -> {
                  String c = "/api/cards/" + s.card() + "/comments";
                  Upload png = r.keep(T4Compat.uploadPng(bob, "a-supprimer.png"));
                  int byBob =
                      id(
                          r.record(
                              "Bob commente avec image",
                              post(
                                  s,
                                  bob,
                                  c,
                                  T4Compat.content("<p><img src=\"" + png.url() + "\"></p>"))));
                  int byBob2 =
                      id(r.record("Bob commente", post(s, bob, c, T4Compat.content("<p>b</p>"))));
                  r.record("auteur supprime", delete(s, bob, "/api/comments/" + byBob));
                  r.record("encore", delete(s, bob, "/api/comments/" + byBob));
                  r.record("owner supprime", delete(s, alice, "/api/comments/" + byBob2));
                  r.record("fiche", get(alice, "/api/cards/" + s.card()));
                  r.record("historique", get(alice, "/api/cards/" + s.card() + "/activity"));
                }))
        .extracting(Side::base)
        .containsExactly(SYMFONY, BOARD);
  }

  // ------------------------------------------------------------------ notifications

  @Test
  @DisplayName(
      "SC-COMMENT-015 — notifications card_comment : même ensemble (destinataire, type, message) des deux côtés ; jamais l'auteur")
  void notificationsAsASet() {
    List<Side> sides =
        T4Compat.twin(
            "Jumeau notifications T4",
            alice,
            bob,
            (s, r) -> {
              T2Compat.addMember(alice, s.board(), carol);
              r.record(
                  "mention",
                  post(
                      s,
                      alice,
                      "/api/cards/" + s.card() + "/comments",
                      T4Compat.content(
                          "<p>t4-secret-notif @Carol Miroir T4 "
                              + "a".repeat(120)
                              + " 😀 fin</p>")));
            });
    Side onSymfony = sides.getFirst();
    Side onBoard = sides.get(1);
    assertThat(onBoard.base()).isEqualTo(BOARD);
    for (Account who : List.of(bob, carol)) {
      Map<String, Integer> expected = T4Compat.commentNotifications(who, onSymfony.card());
      assertThat(expected).as("Symfony notifie %s", who.name()).isNotEmpty();
      await()
          .atMost(Duration.ofSeconds(30))
          .untilAsserted(() ->
              assertThat(T4Compat.commentNotifications(who, onBoard.card()))
                  .as("board-service (outbox livrée) notifie %s", who.name())
                  .isEqualTo(expected));
    }
    assertThat(T4Compat.commentNotifications(alice, onBoard.card()))
        .as("jamais l'auteur")
        .isEmpty();
  }
}

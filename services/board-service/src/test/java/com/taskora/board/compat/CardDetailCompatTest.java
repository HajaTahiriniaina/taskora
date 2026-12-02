package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-004, SC-CARD-039 — fiche carte : les corps de {@code GET /api/cards/{id}} sont identiques
 * sur les deux amonts (pièces jointes avec {@code commentId}, {@code attachmentCount}, {@code
 * coverImage}, {@code commentCount}, {@code checklistTotal/Done}, {@code customValues}), les
 * données des autres domaines sont relues à chaque requête (R9) : une pièce jointe ajoutée par
 * Symfony est visible à la requête suivante de board-service.
 *
 * <p>Les données sont écrites par Symfony (le seul à écrire commentaires, checklist, champs, pièces
 * jointes avant T3 et T4). Aucune échéance : E31 (valeur de {@code dueDate} relue) est couvert par
 * {@link DueDateCompatTest}. Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class CardDetailCompatTest {
  static Account alice;
  static Account bob;
  static Account outsider;
  static int board;
  static int list;
  static int card;
  static int imageAttachment;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Fiche");
    bob = CompatStack.register("Bob Fiche");
    outsider = CompatStack.register("Olivier Fiche");
    board = T2Compat.createBoard(SYMFONY, alice, "Fiche riche");
    T2Compat.addMember(alice, board, bob);
    JsonNode b = T2Compat.getBoard(SYMFONY, alice, board);
    list = T2Compat.listIds(b).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Fiche riche").get("id").asInt();

    // Étiquette, assigné, description riche, champs personnalisés
    int label =
        json(send(
                SYMFONY,
                alice,
                "POST",
                "/api/boards/" + board + "/labels",
                "{\"name\":\"Urgent fiche\",\"color\":\"#ef4444\"}"))
            .get("id")
            .asInt();
    T2Compat.patchCard(
        SYMFONY,
        alice,
        card,
        "{\"description\":\"<p>Texte <strong>riche</strong> avec un <a href=\\\"https://exemple.test/x\\\">lien</a></p>\","
            + "\"labelIds\":["
            + label
            + "],\"priority\":\"high\"}");
    send(
        SYMFONY,
        alice,
        "POST",
        "/api/cards/" + card + "/assignees",
        "{\"userId\":" + bob.id() + "}");
    JsonNode checkbox =
        json(
            send(
                SYMFONY,
                alice,
                "POST",
                "/api/boards/" + board + "/custom-fields",
                "{\"name\":\"Bloquant\",\"type\":\"checkbox\"}"));
    send(
        SYMFONY,
        alice,
        "PUT",
        "/api/cards/" + card + "/custom-fields/" + checkbox.get("id").asInt(),
        "{\"value\":true}");
    JsonNode select =
        json(
            send(
                SYMFONY,
                alice,
                "POST",
                "/api/boards/" + board + "/custom-fields",
                "{\"name\":\"Client\",\"type\":\"select\",\"options\":[{\"id\":\"acme\",\"label\":\"ACME\"},{\"id\":\"opt_é\",\"label\":\"Société é\"}]}"));
    send(
        SYMFONY,
        alice,
        "PUT",
        "/api/cards/" + card + "/custom-fields/" + select.get("id").asInt(),
        "{\"value\":\"opt_é\"}");

    // Checklist 4 éléments dont 2 faits
    for (int i = 1; i <= 4; i++) {
      JsonNode item =
          json(
              send(
                  SYMFONY,
                  alice,
                  "POST",
                  "/api/cards/" + card + "/checklist",
                  "{\"content\":\"Étape " + i + "\"}"));
      if (i <= 2) {
        send(
            SYMFONY, alice, "PATCH", "/api/checklist/" + item.get("id").asInt(), "{\"done\":true}");
      }
    }

    // Pièces jointes : une image (couverture), un PDF ; commentaires dont un avec un fichier
    imageAttachment =
        T2Compat.attach(alice, card, "couverture.png", "image/png", T2Compat.PNG).get("id").asInt();
    T2Compat.attach(
        alice,
        card,
        "rapport.pdf",
        "application/pdf",
        "%PDF-1.4 test".getBytes(StandardCharsets.UTF_8));
    T2Compat.patchCard(SYMFONY, alice, card, "{\"coverAttachmentId\":" + imageAttachment + "}");
    send(
        SYMFONY,
        alice,
        "POST",
        "/api/cards/" + card + "/comments",
        "{\"content\":\"<p>Premier commentaire</p>\"}");
    Response upload =
        CompatStack.as(SYMFONY, bob)
            .multiPart(
                "file",
                "dans-le-commentaire.pdf",
                "%PDF-1.4 commentaire".getBytes(StandardCharsets.UTF_8),
                "application/pdf")
            .post("/api/uploads");
    String url = json(upload).get("url").asString();
    Response comment =
        send(
            SYMFONY,
            bob,
            "POST",
            "/api/cards/" + card + "/comments",
            "{\"content\":\"<p>Voir <a href=\\\""
                + url
                + "\\\">📎 dans-le-commentaire.pdf</a></p>\"}");
    assertThat(comment.statusCode()).as(comment.asString()).isEqualTo(201);
  }

  @Test
  @DisplayName(
      "SC-CARD-004 / SC-CARD-039 — GET /api/cards/{id} : corps identiques sur les deux amonts pour le propriétaire et le membre")
  void detailIdenticalOnBothUpstreams() {
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/cards/" + card, null);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-039 — la fiche expose attachments[] avec commentId, attachmentCount, coverImage, commentCount, checklistTotal/Done, customValues (valeurs de la fiche de Symfony reprises à l'identique)")
  void detailCarriesTheOtherDomainsData() {
    JsonNode viaSymfony = T2Compat.getCard(SYMFONY, alice, card);
    JsonNode viaBoard = T2Compat.getCard(BOARD, alice, card);
    assertThat(viaBoard).isEqualTo(viaSymfony);
    assertThat(viaBoard.get("attachmentCount").asInt()).isEqualTo(3);
    assertThat(viaBoard.get("attachments")).hasSize(3);
    assertThat(
            viaBoard.get("attachments").findValues("commentId").stream().filter(n -> !n.isNull()))
        .as("une pièce jointe postée dans un commentaire porte son commentId")
        .hasSize(1);
    assertThat(viaBoard.get("commentCount").asInt()).isEqualTo(2);
    assertThat(viaBoard.get("checklistTotal").asInt()).isEqualTo(4);
    assertThat(viaBoard.get("checklistDone").asInt()).isEqualTo(2);
    assertThat(viaBoard.get("customValues").size()).isEqualTo(2);
    assertThat(viaBoard.get("coverImage").asString()).startsWith("/uploads/");
    assertThat(viaBoard.get("coverAttachmentId").asInt()).isEqualTo(imageAttachment);
  }

  @Test
  @DisplayName(
      "SC-CARD-039 — pièce jointe ajoutée par Symfony : visible dès la requête suivante de board-service (compteur, liste, historique), sans donnée périmée")
  void attachmentAddedBySymfonyIsVisibleOnTheNextRequest() {
    int cardId = T2Compat.createCard(SYMFONY, alice, list, "Fiche pièce jointe").get("id").asInt();
    JsonNode before = T2Compat.getCard(BOARD, alice, cardId);
    assertThat(before.get("attachmentCount").asInt()).isZero();

    JsonNode added =
        T2Compat.attach(
            alice,
            cardId,
            "ajoutee-par-symfony.pdf",
            "application/pdf",
            "%PDF-1.4 ajout".getBytes(StandardCharsets.UTF_8));

    JsonNode after = T2Compat.getCard(BOARD, alice, cardId);
    assertThat(after.get("attachmentCount").asInt()).isEqualTo(1);
    assertThat(after.get("attachments")).hasSize(1);
    assertThat(after.get("attachments").get(0).get("id").asInt())
        .isEqualTo(added.get("id").asInt());
    assertThat(after.get("attachments").get(0).get("commentId").isNull()).isTrue();
    assertThat(after).isEqualTo(T2Compat.getCard(SYMFONY, alice, cardId));
    JsonNode activity = json(send(BOARD, alice, "GET", "/api/cards/" + cardId + "/activity", null));
    assertThat(activity.get("items").get(0).get("type").asString()).isEqualTo("attachment");
    assertThat(activity.get("items").get(0).get("data").get("name").asString())
        .isEqualTo("ajoutee-par-symfony.pdf");
  }

  @Test
  @DisplayName(
      "SC-CARD-004 — carte archivée lisible (200) et identique des deux côtés ; carte dans la corbeille → 404 identique ; non-membre → 404 identique")
  void archivedTrashedAndNonMember() {
    int archived = T2Compat.createCard(SYMFONY, alice, list, "Fiche archivée").get("id").asInt();
    assertThat(
            send(SYMFONY, alice, "POST", "/api/cards/" + archived + "/archive", null).statusCode())
        .isEqualTo(200);
    T2Compat.assertSame(alice, "GET", "/api/cards/" + archived, null);
    assertThat(send(BOARD, alice, "GET", "/api/cards/" + archived, null).statusCode())
        .isEqualTo(200);

    int trashed = T2Compat.createCard(SYMFONY, alice, list, "Fiche corbeille").get("id").asInt();
    assertThat(send(SYMFONY, alice, "DELETE", "/api/cards/" + trashed, null).statusCode())
        .isEqualTo(204);
    T2Compat.assertSame(alice, "GET", "/api/cards/" + trashed, null);
    assertThat(send(BOARD, alice, "GET", "/api/cards/" + trashed, null).statusCode())
        .isEqualTo(404);

    T2Compat.assertSame(outsider, "GET", "/api/cards/" + card, null);
    T2Compat.assertSame(alice, "GET", "/api/cards/99999999", null);
  }

  @Test
  @DisplayName(
      "SC-CARD-039 — page de liste et chargement groupé : mêmes compteurs de pièces jointes, de commentaires et de checklist des deux côtés")
  void cardPagesCarryTheSameCounters() {
    T2Compat.assertSame(alice, "GET", "/api/lists/" + list + "/cards", null);
    T2Compat.assertSame(alice, "GET", "/api/boards/" + board + "/cards?lists=" + list, null);
  }
}

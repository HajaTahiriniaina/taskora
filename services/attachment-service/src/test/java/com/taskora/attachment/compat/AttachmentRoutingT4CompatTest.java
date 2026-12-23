package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.CLAIM;
import static com.taskora.attachment.compat.AttachmentCompatStack.MARKER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.compat.T4Compat.Piece;
import com.taskora.attachment.compat.T4Compat.Stored;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-069 (critique) — port de stockage de board par l'adresse fixe {@code web:8088}. Passe
 * pilotée par {@code compat.t4.upstream} ({@code attachment} en B4, {@code symfony} en C4). Les
 * trois parcours passent par board-service, qui appelle lui-même {@code inspect}, {@code thumbnail}
 * et {@code release} ; les routes elles-mêmes sont sondées en direct sur l'écoute 8088.
 */
@Tag("compat")
class AttachmentRoutingT4CompatTest {
  private static final boolean T4 =
      "attachment".equals(System.getProperty("compat.t4.upstream", "attachment"));
  private static final String BOARD =
      System.getProperty("compat.board.url", "http://localhost:8083");

  private static Account alice;

  @BeforeAll
  static void account() {
    alice = T4Compat.register("routage");
  }

  private static Piece boardComment(int card, String name, byte[] bytes) {
    Stored file = T4Compat.upload(alice, name, bytes);
    Response r =
        as(BOARD, alice)
            .contentType("application/json")
            .body(T4Compat.commentBody(file, name))
            .post("/api/cards/" + card + "/comments");
    assertThat(r.statusCode())
        .as("commentaire sur board-service (503 = inspection refusée) : %s", r.asString())
        .isEqualTo(201);
    JsonNode attachments = json(r).get("attachments");
    assertThat(attachments.size()).as("pièce jointe créée par board").isEqualTo(1);
    JsonNode attachment = attachments.get(0);
    assertThat(attachment.get("name").asString()).isEqualTo(name);
    assertThat(attachment.get("size").asLong()).isEqualTo(bytes.length);
    Piece piece = T4Compat.piece(attachment);
    assertThat(piece.key()).isEqualTo(file.key());
    return piece;
  }

  private static Piece listed(int card, long id) {
    Response r = as(SYMFONY, alice).get("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).isEqualTo(200);
    for (JsonNode n : json(r)) {
      if (n.get("id").asLong() == id) {
        return T4Compat.piece(n);
      }
    }
    throw new AssertionError("pièce jointe absente de la liste de la carte");
  }

  private static Piece cover(int card, Piece image) {
    Response r =
        as(BOARD, alice)
            .contentType("application/json")
            .body("{\"coverAttachmentId\":" + image.id() + "}")
            .patch("/api/cards/" + card);
    assertThat(r.statusCode()).as("couverture : %s", r.asString()).isEqualTo(200);
    assertThat(json(r).get("coverAttachmentId").asLong()).isEqualTo(image.id());
    return listed(card, image.id());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 parcours 1 — commentaire avec fichier sur board-service : inspection par"
          + " l'adresse fixe, pièce jointe au bon type et à la bonne taille")
  void commentWithFile() {
    int card = T4Compat.card(alice);
    Piece piece = boardComment(card, "t4-compat-note.pdf", T3Compat.corpus("pdf-minimal.pdf"));
    assertThat(listed(card, piece.id()).key()).isEqualTo(piece.key());
    T4Compat.assertPresent(piece.keys());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 parcours 2 — couverture choisie sur board-service : miniature WebP créée par"
          + " l'adresse fixe")
  void coverThumbnail() throws IOException {
    int card = T4Compat.card(alice);
    Piece image = boardComment(card, "t4-compat-couverture.png", T2Images.png(1200, 900));
    assertThat(image.thumbKey()).isNull();
    Piece covered = cover(card, image);
    assertThat(covered.thumbKey()).as("miniature de la couverture").matches(T4Compat.THUMB_KEY);
    ImageDimensions d = T2Compat.dimensions("/uploads/" + covered.thumbKey()).orElseThrow();
    assertThat(new int[] {d.width(), d.height()}).containsExactly(640, 480);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 parcours 3 — suppression définitive d'une carte sur board-service : la"
          + " libération passe par l'adresse fixe et aucun objet de la carte ne reste")
  void permanentDeletion() {
    int card = T4Compat.card(alice);
    Piece note = boardComment(card, "t4-compat-purge.pdf", T3Compat.corpus("pdf-minimal.pdf"));
    Piece image = boardComment(card, "t4-compat-purge.png", T2Images.png(1200, 900));
    Piece covered = cover(card, image);
    Response uploaded =
        as(SYMFONY, alice)
            .multiPart("file", "t4-compat-jointe.png", T2Images.png(900, 700), "image/png")
            .post("/api/cards/" + card + "/attachments");
    assertThat(uploaded.statusCode()).isEqualTo(201);
    Piece direct = T4Compat.piece(json(uploaded));
    List<String> keys = new ArrayList<>(note.keys());
    keys.addAll(covered.keys());
    keys.addAll(direct.keys());
    assertThat(keys).hasSize(5);
    T4Compat.assertPresent(keys);

    Response trashed = as(BOARD, alice).delete("/api/cards/" + card);
    assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(204);
    Response purged = as(BOARD, alice).delete("/api/trash/cards/" + card);
    assertThat(purged.statusCode()).as(purged.asString()).isEqualTo(204);

    await()
        .atMost(Duration.ofSeconds(120))
        .pollInterval(Duration.ofSeconds(1))
        .until(() -> keys.stream().noneMatch(T4Compat::exists));
    T4Compat.assertGone("carte purgée", keys);
  }

  private static void assertUpstream(String label, Response r) {
    assertThat("attachment".equals(r.getHeader(MARKER)))
        .as("%s : %s=%s", label, MARKER, r.getHeader(MARKER))
        .isEqualTo(T4);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-066 inspect, thumbnail et release sur web:8088 suivent l'amont de"
          + " T4, chaîne de requête ignorée")
  void storageRoutesFollowUpstream() {
    Stored file = T4Compat.upload(alice, "t4-compat-route.pdf", T3Compat.corpus("pdf-minimal.pdf"));
    Response inspected = T4Compat.inspect(CLAIM, List.of(file.key()));
    assertThat(inspected.statusCode()).as(inspected.asString()).isEqualTo(200);
    assertThat(json(inspected).get("objects").get(file.key()).get("type").asString())
        .isEqualTo("application/pdf");
    assertUpstream("inspect", inspected);

    Piece image =
        T4Compat.commentPiece(
            alice, T4Compat.card(alice), "t4-compat-route.png", T2Images.png(1200, 900));
    Response thumbnail = T4Compat.thumbnail(CLAIM, image.id() + "");
    assertThat(thumbnail.statusCode()).as(thumbnail.asString()).isEqualTo(200);
    assertThat(json(thumbnail).get("thumbKey").asString()).matches(T4Compat.THUMB_KEY);
    assertUpstream("thumbnail", thumbnail);

    String queried = T4Compat.RELEASE + "?x=1";
    Response released =
        T4Compat.post(
            CLAIM,
            queried,
            T4Compat.releaseBody(UUID.randomUUID().toString(), List.of(file.key())));
    T4Compat.assertCounts("release", released, 1, 0);
    assertUpstream("release", released);
    T4Compat.assertGone("release par web:8088", List.of(file.key()));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 sur web:8088, l'ancien secret de board n'est accepté que par Symfony, et"
          + " l'absence de secret refusée par les deux amonts")
  void oldSecretFollowsUpstream() {
    byte[] body = T4Compat.inspectBody(List.of("t4-compat")).getBytes(StandardCharsets.UTF_8);
    String old = AttachmentCompatStack.secret("INTERNAL_SECRET_BOARD_TO_SYMFONY");
    assertThat(T4Compat.post(CLAIM, T4Compat.INSPECT, old, body).statusCode())
        .isEqualTo(T4 ? 401 : 200);
    assertThat(T4Compat.post(CLAIM, T4Compat.INSPECT, null, body).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 SC-ATTACH-066 seul le POST exact est relayé : autre méthode, chemin voisin et"
          + " écoute 80 → 404")
  void onlyExactPostIsRelayed() {
    String body = T4Compat.inspectBody(List.of("t4-compat"));
    for (String path :
        List.of(
            "/internal/storage/inconnu",
            "/internal/storage/inspect/",
            "/internal/attachments/abc/thumbnail")) {
      Response r = T4Compat.post(CLAIM, path, body);
      assertThat(r.statusCode()).as(path).isEqualTo(404);
      assertThat(r.getHeader(MARKER)).as(path).isNotEqualTo("attachment");
    }
    Response get =
        given()
            .baseUri(CLAIM)
            .header(T4Compat.SECRET_HEADER, T4Compat.secret())
            .get(T4Compat.INSPECT);
    assertThat(get.statusCode()).isEqualTo(404);
    assertThat(T4Compat.post(WEB, T4Compat.INSPECT, body).statusCode()).isEqualTo(404);
  }
}

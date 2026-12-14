package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.JSON;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-039 — jeton réellement émis par identity-service ({@code uid}) : {@code /content} rendu
 * identique par Symfony et attachment-service (réserve R3 de la recette T1).
 *
 * <p>Le compte est inscrit <b>par identity-service</b>, qui le projette dans {@code taskora.user}
 * dans la même transaction : un compte inscrit par Symfony n'existe pas dans {@code
 * identity.user_account} et ne pourrait pas s'y connecter sans reprise.
 */
@Tag("compat")
class IdentityTokenCompatTest {
  private static final String IDENTITY =
      System.getProperty("compat.identity.url", "http://localhost:8082");
  private static final byte[] BYTES =
      "%PDF-1.4\n% att-compat jeton identity\n".getBytes(StandardCharsets.UTF_8);

  private static Account account;
  private static int attachment;

  private static Response identityPost(String path, String body) {
    return given().baseUri(IDENTITY).contentType("application/json").body(body).post(path);
  }

  @BeforeAll
  static void seed() {
    String email = "att-compat-" + UUID.randomUUID() + "@exemple.test";
    String password = "motdepasse-compat-" + UUID.randomUUID();
    Response registered =
        identityPost(
            "/api/auth/register",
            "{\"name\":\"att-compat-identity\",\"email\":\""
                + email
                + "\",\"password\":\""
                + password
                + "\"}");
    assertThat(registered.statusCode())
        .as("inscription identity : %s", registered.statusCode())
        .isEqualTo(201);
    Response login =
        identityPost(
            "/api/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    assertThat(login.statusCode()).as("connexion identity").isEqualTo(200);
    JsonNode body = json(login);
    account = new Account(body.get("user").get("id").asInt(), email, body.get("token").asString());

    int card = AttachmentCompatStack.card(account);
    Response uploaded =
        as(SYMFONY, account)
            .multiPart("file", "att-compat-identity.pdf", BYTES, "application/pdf")
            .post("/api/cards/" + card + "/attachments");
    assertThat(uploaded.statusCode()).as("téléversement : %s", uploaded.asString()).isEqualTo(201);
    attachment = json(uploaded).get("id").asInt();
  }

  @Test
  @DisplayName("SC-ATTACH-039 — le jeton d'identity porte uid et username du compte")
  void tokenCarriesUid() {
    JsonNode claims =
        JSON.readTree(
            new String(
                Base64.getUrlDecoder().decode(account.token().split("\\.")[1]),
                StandardCharsets.UTF_8));
    assertThat(claims.path("uid").asInt()).isEqualTo(account.id());
    assertThat(claims.path("username").asString()).isEqualTo(account.email());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — /content avec un jeton d'identity : Symfony et attachment identiques (GET et"
          + " HEAD), octets égaux au téléversement")
  void contentIdenticalOnBothSides() {
    String path = "/api/attachments/" + attachment + "/content";
    for (String method : List.of("GET", "HEAD")) {
      Response symfony =
          as(SYMFONY, account).header("Host", T1MirrorSeed.HOST).request(method, path);
      Response ours =
          as(ATTACHMENT, account).header("Host", T1MirrorSeed.HOST).request(method, path);
      assertThat(symfony.statusCode()).as("Symfony %s", method).isEqualTo(200);
      assertThat(ours.statusCode()).as("attachment %s", method).isEqualTo(200);
      for (String header :
          List.of("Content-Type", "Content-Length", "Cache-Control", "X-Content-Type-Options")) {
        assertThat(ours.getHeader(header))
            .as("%s %s", method, header)
            .isEqualTo(symfony.getHeader(header));
      }
      if ("GET".equals(method)) {
        assertThat(symfony.asByteArray()).isEqualTo(BYTES);
        assertThat(ours.asByteArray()).isEqualTo(BYTES);
      }
    }
  }
}

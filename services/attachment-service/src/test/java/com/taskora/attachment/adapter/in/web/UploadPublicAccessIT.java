package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-015 (critique), 041 — {@code /uploads/**} est public (pare-feu {@code PUBLIC_ACCESS} de
 * Symfony, E6) : aucun jeton exigé, un jeton invalide, expiré ou falsifié est ignoré (même réponse
 * qu'anonyme, jamais 401), une pièce de carte en corbeille ou d'un tableau en corbeille reste
 * servie (aucun contrôle d'accès, parité), et aucune requête d'authentification n'est faite.
 */
class UploadPublicAccessIT extends T1WebTestBase {
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
  private static String key;
  private static String trashedKey;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    T1Data.Store store = T1Data.local();
    key = T1Data.key("photo.png");
    T1Data.attachment(9801, 9501, "photo.png", key, PNG.length);
    store.put(key, PNG);
    trashedKey = T1Data.key("corbeille.png");
    T1Data.attachment(9802, 9505, "corbeille.png", trashedKey, PNG.length);
    store.put(trashedKey, PNG);
  }

  @Test
  @DisplayName("SC-ATTACH-015 — sans jeton : 200, jamais 401, une seule requête SQL (le nom)")
  void anonymous() {
    T1Instrumentation.reset();
    Response r = get(upload(key));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("WWW-Authenticate")).isNull();
    assertThat(T1Instrumentation.sqlCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-015 — jeton expiré, falsifié, d'une autre clé, alg none, illisible, schéma Basic :"
          + " ignorés, réponse identique à celle d'un anonyme")
  void invalidTokenIgnored() {
    Response anonymous = get(upload(key));
    String email = T1Data.email(T1Data.ALICE);
    for (String h :
        new String[] {
          "Authorization: Bearer " + Jwt.expired(email),
          "Authorization: Bearer " + Jwt.tampered(email),
          "Authorization: Bearer " + Jwt.signedByOtherKey(email),
          "Authorization: Bearer " + Jwt.algNone(email),
          "Authorization: Bearer abc.def.ghi",
          "Authorization: Basic abc",
          "Authorization: Bearer"
        }) {
      Response r = get(upload(key), h);
      assertThat(r.status()).as(h).isEqualTo(200);
      assertThat(r.body()).as(h).isEqualTo(anonymous.body());
      assertThat(r.header("Content-Disposition"))
          .as(h)
          .isEqualTo(anonymous.header("Content-Disposition"));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-015 — jeton valide : même réponse qu'anonyme (aucun traitement par compte)")
  void validTokenSameAsAnonymous() {
    Response anonymous = get(upload(key));
    Response alice = getAs(T1Data.ALICE, upload(key));
    Response eve = getAs(T1Data.EVE, upload(key));
    for (Response r : new Response[] {alice, eve}) {
      assertThat(r.status()).isEqualTo(200);
      assertThat(r.body()).isEqualTo(anonymous.body());
      assertThat(r.names()).isEqualTo(anonymous.names());
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — pièce d'une carte dans un tableau en corbeille : toujours servie (la zone"
          + " /uploads ne contrôle aucun accès)")
  void trashedBoardStillServed() {
    Response r = get(upload(trashedKey));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.body()).isEqualTo(PNG);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-015 — les erreurs d'une clé inconnue restent les pages HTML de Symfony pour un"
          + " jeton invalide (jamais le JSON 401)")
  void errorsAreHtmlEvenWithBadToken() {
    String absent = T1Data.key("absent.png");
    T1Assert.assertHtml404(
        get(upload(absent), "Authorization: Bearer " + Jwt.expired(T1Data.email(T1Data.ALICE))));
    assertThat(new String(get(upload(absent)).body(), StandardCharsets.UTF_8)).contains("<html");
  }
}

package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Assert;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Contrat de {@code GET|HEAD /api/attachments/{id}/content} commun aux deux pilotes (constaté
 * identique au miroir) : ordre des contrôles 405, 401, E12, accès, stockage, 200. Les classes
 * concrètes ({@code LocalContentIT}, {@code S3ContentIT}) fournissent le dépôt d'objets.
 */
abstract class ContentContract extends T1WebTestBase {
  protected static final byte[] BYTES =
      "contenu de la pièce jointe de test".getBytes(StandardCharsets.UTF_8);
  private static int ids = 9600;

  protected abstract T1Data.Store store();

  /** Ligne + objet sur la carte 9501 ; rend l'identifiant. */
  protected int seed(String name, byte[] content, long sizeInBase) {
    int id = ++ids;
    String key = T1Data.key(name);
    T1Data.attachment(id, 9501, name, key, sizeInBase);
    if (content != null) {
      store().put(key, content);
    }
    return id;
  }

  private static void assertJson404(Response r, String message) {
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.text()).isEqualTo("{\"error\":\"" + message + "\"}");
  }

  static void assertLexik401(Response r, String message) {
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.text()).isEqualTo("{\"code\":401,\"message\":\"" + message + "\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-009 — 200 : exactement Cache-Control max-age=3600 private, Content-Length = taille"
          + " en base, application/octet-stream, nosniff ; octets de l'objet ; aucun autre en-tête")
  void ok() {
    int id = seed("rapport.pdf", BYTES, BYTES.length);
    Response r = getAs(T1Data.ALICE, content(id));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Cache-Control")).isEqualTo("max-age=3600, private");
    assertThat(r.header("Content-Length")).isEqualTo(String.valueOf(BYTES.length));
    assertThat(r.header("Content-Type")).isEqualTo("application/octet-stream");
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
    T1Assert.assertOnlyHeaders(
        r, "cache-control", "content-length", "content-type", "x-content-type-options");
    assertThat(r.body()).isEqualTo(BYTES);
  }

  @Test
  @DisplayName("SC-ATTACH-009 — membre non propriétaire (Bob) : 200 ; carte archivée : 200")
  void memberAndArchived() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    assertThat(getAs(T1Data.BOB, content(id)).status()).isEqualTo(200);
    int archived = 9990;
    String key = T1Data.key("archive.pdf");
    T1Data.attachment(archived, 9502, "archive.pdf", key, BYTES.length);
    store().put(key, BYTES);
    assertThat(getAs(T1Data.ALICE, content(archived)).status()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-009 — HEAD : mêmes statut et en-têtes que GET, sans corps ; l'objet absent est"
          + " détecté (404) sans téléchargement")
  void head() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    Response get = getAs(T1Data.ALICE, content(id));
    Response head =
        RawHttp.send(
            port, "HEAD", content(id), "Authorization: Bearer " + T1Data.token(T1Data.ALICE));
    assertThat(head.status()).isEqualTo(200);
    assertThat(head.body()).isEmpty();
    for (String h :
        new String[] {
          "Cache-Control", "Content-Length", "Content-Type", "X-Content-Type-Options"
        }) {
      assertThat(head.header(h)).as(h).isEqualTo(get.header(h));
    }
    int absent = seed("absent.pdf", null, 10);
    Response h2 =
        RawHttp.send(
            port, "HEAD", content(absent), "Authorization: Bearer " + T1Data.token(T1Data.ALICE));
    assertThat(h2.status()).isEqualTo(404);
    assertThat(h2.body()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-009 — Range, If-Range, If-Modified-Since, If-None-Match ignorés : 200 complet,"
          + " jamais 206 ni 304")
  void rangeAndConditionalsIgnored() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    for (String h :
        new String[] {
          "Range: bytes=0-3",
          "Range: bytes=999-",
          "If-Range: x",
          "If-Modified-Since: Fri, 01 Jan 2100 00:00:00 GMT",
          "If-None-Match: *"
        }) {
      Response r = getAs(T1Data.ALICE, content(id), h);
      assertThat(r.status()).as(h).isEqualTo(200);
      assertThat(r.body()).as(h).isEqualTo(BYTES);
      assertThat(r.header("Content-Range")).as(h).isNull();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-009 — SC-ATTACH-017 : objet absent du stockage : 404 « Ressource introuvable. »"
          + " (DV-11), pas 500")
  void absentObject() {
    int id = seed("absent.pdf", null, 10);
    assertJson404(getAs(T1Data.ALICE, content(id)), "Ressource introuvable.");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — AF-T1-12 : objet plus petit que la taille en base : Content-Length de la"
          + " base, tous les octets de l'objet puis connexion fermée (corps incomplet)")
  void smallerObject() {
    int id = seed("petit.pdf", BYTES, BYTES.length + 50L);
    Response r = getAs(T1Data.ALICE, content(id));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Length")).isEqualTo(String.valueOf(BYTES.length + 50));
    assertThat(r.body()).isEqualTo(BYTES);
    assertThat(r.complete()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — AF-T1-12 : objet plus grand que la taille en base : en-têtes puis 0 octet,"
          + " connexion fermée")
  void largerObject() {
    int id = seed("grand.pdf", BYTES, 5);
    Response r = getAs(T1Data.ALICE, content(id));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Length")).isEqualTo("5");
    assertThat(r.body()).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-009 — objet vide, taille 0 : 200, Content-Length 0")
  void emptyObject() {
    int id = seed("vide.pdf", new byte[0], 0);
    Response r = getAs(T1Data.ALICE, content(id));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Length")).isEqualTo("0");
    assertThat(r.body()).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-039 — sans jeton : 401 Lexik « JWT Token not found » + WWW-Authenticate")
  void noToken() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    T1Instrumentation.reset();
    assertLexik401(get(content(id)), "JWT Token not found");
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — schéma en minuscules (strcasecmp de Lexik) : « bearer x » est extrait, 401"
          + " « Invalid JWT Token »")
  void lowercaseSchemeIsExtracted() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    assertLexik401(get(content(id), "Authorization: bearer x"), "Invalid JWT Token");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"Basic abc", "Bearer", "Bearer ", "Token abc"})
  @DisplayName(
      "SC-ATTACH-039 — schéma autre que Bearer ou jeton vide : 401 « JWT Token not found »")
  void badScheme(String authorization) {
    int id = seed("a.pdf", BYTES, BYTES.length);
    assertLexik401(get(content(id), "Authorization: " + authorization), "JWT Token not found");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — jeton expiré : « Expired JWT Token » ; falsifié, autre clé, alg none,"
          + " illisible : « Invalid JWT Token »")
  void invalidTokens() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    String email = T1Data.email(T1Data.ALICE);
    assertLexik401(
        get(content(id), "Authorization: Bearer " + Jwt.expired(email)), "Expired JWT Token");
    for (String t :
        new String[] {
          Jwt.tampered(email), Jwt.signedByOtherKey(email), Jwt.algNone(email), "abc.def.ghi", "x"
        }) {
      assertLexik401(get(content(id), "Authorization: Bearer " + t), "Invalid JWT Token");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — jeton valide d'un compte inconnu de la base : 401, même forme que les autres"
          + " refus d'authentification")
  void unknownUser() {
    int id = seed("a.pdf", BYTES, BYTES.length);
    Response r = get(content(id), "Authorization: Bearer " + Jwt.unknownUser());
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — le 401 passe avant le contrôle de l'identifiant : « abc » sans jeton → 401,"
          + " avec jeton → 404")
  void authBeforeId() {
    assertLexik401(get(content("abc")), "JWT Token not found");
    assertJson404(getAs(T1Data.ALICE, content("abc")), "Ressource introuvable.");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "abc",
        "1abc",
        "01",
        "1.5",
        "%201",
        "+1",
        "0",
        "-1",
        "99999999999",
        "2147483648",
        "1e3",
        "0x1",
        "%00",
        "1%00"
      })
  @DisplayName(
      "SC-ATTACH-039 — DV-12 : identifiant hors E12 : 404 « Ressource introuvable. », aucune requête"
          + " d'accès ni lecture du stockage (même « 01 », « 1.5 », « %201 » que Symfony prenait pour 1)")
  void idOutsideE12(String id) {
    int real = seed("a.pdf", BYTES, BYTES.length);
    assertThat(real).isNotEqualTo(1);
    T1Instrumentation.reset();
    Response r = getAs(T1Data.ALICE, "/api/attachments/" + id + "/content");
    assertJson404(r, "Ressource introuvable.");
    assertThat(T1Instrumentation.attachmentStatements()).isEmpty();
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
  @DisplayName(
      "SC-ATTACH-039 — méthode autre que GET/HEAD : 405 JSON avant l'authentification, sans en-tête"
          + " Allow, corps encodé comme JsonResponse (guillemets en u0022, barres échappées)")
  void methodNotAllowed(String method) {
    assertMethodNotAllowed(method, "/api/attachments/4/content");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — 405 avec chaîne de requête : le message ne la contient pas (RouterListener de"
          + " Symfony : getUriForPath(getPathInfo()))")
  void methodNotAllowedIgnoresQueryString() {
    assertMethodNotAllowed("POST", "/api/attachments/4/content?a=1&b=2");
  }

  /**
   * Message de {@code RouterListener} ({@code symfony/http-kernel}) : méthode puis {@code
   * getUriForPath(getPathInfo())}, donc schéma, hôte et chemin sans requête ; corps de {@code
   * JsonResponse} (options 15 : le guillemet d'une chaîne s'écrit en séquence u0022).
   */
  private void assertMethodNotAllowed(String method, String target) {
    Response r = RawHttp.send(port, method, target, "Content-Length: 0");
    assertThat(r.status()).isEqualTo(405);
    assertThat(r.header("Allow")).isNull();
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.text())
        .isEqualTo(
            "{\"error\":\"No route found for \\u0022"
                + method
                + " http:\\/\\/"
                + RawHttp.HOST
                + "\\/api\\/attachments\\/4\\/content\\u0022: Method Not Allowed (Allow: GET)\"}");
  }
}

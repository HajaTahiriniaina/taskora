package com.taskora.gateway.compat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/**
 * Corpus symbolique du miroir (SC-GW-002, SC-GW-029) : suite ordonnée de requêtes, jouée sur un jeu
 * de données neuf à chaque passe. Les repères {@code {…}} sont remplis par les réponses
 * précédentes. Aucun accès à la pile ici : {@code GatewayMirrorScopeTest} le lit sans elle.
 */
final class MirrorCorpus {
  static final String GD1 = "GD-1";
  static final String GD3 = "GD-3";
  static final String GD4 = "GD-4";
  static final String GD5 = "GD-5";
  static final int MIB = 1024 * 1024;

  enum Who {
    OWNER,
    MEMBER,
    OUTSIDER,
    NONE,
    INVALID
  }

  /** Corps : octets et type, ou longueur seulement annoncée (413 jugé sur l'en-tête). */
  record Body(String contentType, byte[] bytes, long declared) {
    static Body json(String text) {
      return new Body("application/json", text.getBytes(StandardCharsets.UTF_8), -1);
    }

    static Body declaredOnly(String contentType, long length) {
      return new Body(contentType, null, length);
    }
  }

  /** Valeur capturée dans la réponse, sous un nom. */
  record Capture(String name, Function<JsonNode, JsonNode> pick) {}

  /**
   * Un cas. {@code expect} vide : tout statut hors 5xx. {@code gap} : écart nommé admis, sinon les
   * deux passes doivent être identiques.
   */
  record Case(
      String label,
      Who who,
      String method,
      String path,
      Body body,
      Set<Integer> expect,
      String gap,
      List<Capture> captures,
      boolean settle) {}

  private final List<Case> cases = new ArrayList<>();

  private MirrorCorpus() {}

  private Case add(Who who, String method, String path, Body body, int status) {
    Set<Integer> expect = status == 0 ? Set.of() : Set.of(status);
    String label = (cases.size() + 1) + " " + who + " " + method + " " + path;
    Case c = new Case(label, who, method, path, body, expect, null, new ArrayList<>(), false);
    cases.add(c);
    return c;
  }

  private Case get(Who who, String path, int status) {
    return add(who, "GET", path, null, status);
  }

  private Case json(Who who, String method, String path, String body, int status) {
    return add(who, method, path, Body.json(body), status);
  }

  private Case bare(Who who, String method, String path, int status) {
    return add(who, method, path, null, status);
  }

  private static void capture(Case c, String name, String pointer) {
    c.captures().add(new Capture(name, n -> n.at(pointer)));
  }

  private void gap(String gap, Who who, String method, String path, Body body) {
    String label = (cases.size() + 1) + " " + gap + " " + method + " " + path;
    cases.add(new Case(label, who, method, path, body, Set.of(), gap, new ArrayList<>(), false));
  }

  static List<Case> cases() {
    MirrorCorpus c = new MirrorCorpus();
    c.identity();
    c.boards();
    c.listsAndCards();
    c.labelsFieldsComments();
    c.attachments();
    c.notifications();
    c.imports();
    c.trash();
    c.errors();
    return List.copyOf(c.cases);
  }

  private void identity() {
    String[][] people = {{"owner", "Olga"}, {"member", "Marc"}, {"outsider", "Eve"}};
    for (String[] p : people) {
      Case c =
          json(
              Who.NONE,
              "POST",
              "/api/auth/register",
              "{\"name\":\""
                  + p[1]
                  + " Miroir\",\"email\":\"gw-"
                  + p[0]
                  + "-{run}@exemple.test\",\"password\":\"motdepasse-{run}\"}",
              201);
      capture(c, p[0] + "Token", "/token");
      capture(c, p[0], "/user/id");
    }
    json(
        Who.NONE,
        "POST",
        "/api/auth/login",
        "{\"email\":\"gw-owner-{run}@exemple.test\",\"password\":\"motdepasse-{run}\"}",
        200);
    json(
        Who.NONE,
        "POST",
        "/api/auth/login",
        "{\"email\":\"gw-owner-{run}@exemple.test\",\"password\":\"faux-mot-de-passe\"}",
        401);
    // Inscription sur invitation (SC-PROD-101 à 108) : mode annoncé, et lien refusé sans compte
    // touché.
    get(Who.NONE, "/api/auth/config", 200);
    json(
        Who.NONE,
        "POST",
        "/api/auth/password-reset",
        "{\"token\":\"jeton-invalide\",\"password\":\"motdepasse-{run}\"}",
        400);
    // Sessions mobiles (SC-MOB-026, 027) : les réponses réussies portent des jetons, donc
    // diffèrent.
    json(Who.NONE, "POST", "/api/auth/refresh", "{\"refreshToken\":\"jeton-invalide\"}", 401);
    json(Who.NONE, "POST", "/api/auth/logout", "{\"refreshToken\":\"jeton-invalide\"}", 204);
    get(Who.OWNER, "/api/me", 200);
    bare(Who.OWNER, "HEAD", "/api/me", 200);
    json(Who.OWNER, "PATCH", "/api/me", "{\"name\":\"Olga Renommée\"}", 200);
    json(Who.NONE, "POST", "/api/auth/register", "{pas du json", 400);
    add(
        Who.NONE,
        "POST",
        "/api/auth/login",
        Body.declaredOnly("application/json", 65L * 1024),
        413);
    // Santé publique, rendue par nginx en legacy et par la gateway sinon : aucun ne lit le jeton.
    get(Who.NONE, "/api/health", 200);
    get(Who.INVALID, "/api/health", 200);
    bare(Who.NONE, "HEAD", "/api/health", 200);
    bare(Who.NONE, "POST", "/api/health", 404);
    get(Who.NONE, "/api/healthz", 404);
  }

  private void boards() {
    capture(
        json(
            Who.OWNER, "POST", "/api/boards", "{\"title\":\"Miroir\",\"withDefaults\":false}", 201),
        "board",
        "/id");
    get(Who.OWNER, "/api/boards", 200);
    get(Who.OWNER, "/api/boards/{board}", 200);
    json(Who.OWNER, "PATCH", "/api/boards/{board}", "{\"description\":\"Décrit / cité\"}", 200);
    bare(Who.OWNER, "POST", "/api/boards/{board}/favorite", 200);
    json(
        Who.OWNER,
        "POST",
        "/api/boards/{board}/members",
        "{\"email\":\"gw-member-{run}@exemple.test\"}",
        201);
    json(Who.OWNER, "PATCH", "/api/boards/{board}/members/{member}", "{\"role\":\"admin\"}", 200);
    json(Who.OWNER, "PATCH", "/api/boards/{board}/members/{member}", "{\"role\":\"member\"}", 200);
    json(
        Who.OWNER,
        "POST",
        "/api/boards/{board}/members",
        "{\"email\":\"gw-attente-{run}@exemple.test\"}",
        202);
    capture(get(Who.OWNER, "/api/boards/{board}", 200), "invitation", "/invitations/0/id");
    bare(Who.OWNER, "DELETE", "/api/boards/{board}/invitations/{invitation}", 204);
  }

  private void listsAndCards() {
    capture(
        json(Who.OWNER, "POST", "/api/boards/{board}/lists", "{\"title\":\"Une\"}", 201),
        "list",
        "/id");
    capture(
        json(Who.OWNER, "POST", "/api/boards/{board}/lists", "{\"title\":\"Deux\"}", 201),
        "other",
        "/id");
    json(Who.OWNER, "POST", "/api/boards/{board}/lists/reorder", "{\"ids\":[{other},{list}]}", 200);
    json(Who.OWNER, "PATCH", "/api/lists/{list}", "{\"title\":\"Une renommée\"}", 200);
    capture(
        json(Who.OWNER, "POST", "/api/lists/{list}/cards", "{\"title\":\"Carte\"}", 201),
        "card",
        "/id");
    get(Who.OWNER, "/api/lists/{list}/cards?q=Car&limit=10&offset=0", 200);
    get(Who.OWNER, "/api/boards/{board}/cards?lists={list}&q=Carte", 200);
    get(Who.OWNER, "/api/cards/{card}", 200);
    json(
        Who.OWNER,
        "PATCH",
        "/api/cards/{card}",
        "{\"description\":\"<p>é &amp; /</p>\",\"dueDate\":\"2031-05-06T10:00:00+00:00\"}",
        200);
    json(Who.OWNER, "POST", "/api/cards/{card}/assignees", "{\"userId\":{member}}", 200);
    json(Who.OWNER, "POST", "/api/cards/{card}/move", "{\"listId\":{other},\"position\":0}", 200);
    bare(Who.OWNER, "POST", "/api/cards/{card}/archive", 200);
    get(Who.OWNER, "/api/boards/{board}/archived", 200);
    bare(Who.OWNER, "POST", "/api/cards/{card}/restore", 200);
    bare(Who.OWNER, "POST", "/api/lists/{list}/archive", 200);
    get(Who.OWNER, "/api/boards/{board}/archived-lists", 200);
    bare(Who.OWNER, "POST", "/api/lists/{list}/restore", 200);
    get(Who.OWNER, "/api/cards/{card}/activity?limit=20", 200);
  }

  private void labelsFieldsComments() {
    capture(
        json(Who.OWNER, "POST", "/api/boards/{board}/labels", "{\"name\":\"Urgent\"}", 201),
        "label",
        "/id");
    json(Who.OWNER, "PATCH", "/api/labels/{label}", "{\"name\":\"Très urgent\"}", 200);
    json(Who.OWNER, "PATCH", "/api/cards/{card}", "{\"labelIds\":[{label}]}", 200);
    capture(
        json(
            Who.OWNER,
            "POST",
            "/api/boards/{board}/custom-fields",
            "{\"name\":\"Réf\",\"type\":\"text\"}",
            201),
        "field",
        "/id");
    json(Who.OWNER, "PATCH", "/api/custom-fields/{field}", "{\"name\":\"Référence\"}", 200);
    json(Who.OWNER, "PUT", "/api/cards/{card}/custom-fields/{field}", "{\"value\":\"A-1\"}", 200);
    capture(
        json(Who.OWNER, "POST", "/api/cards/{card}/checklist", "{\"content\":\"Étape\"}", 201),
        "item",
        "/id");
    json(Who.OWNER, "PATCH", "/api/checklist/{item}", "{\"done\":true}", 200);
    capture(
        json(Who.OWNER, "POST", "/api/cards/{card}/comments", "{\"content\":\"Bonjour\"}", 201),
        "comment",
        "/id");
    get(Who.OWNER, "/api/cards/{card}", 200);
    bare(Who.OWNER, "DELETE", "/api/comments/{comment}", 204);
    bare(Who.OWNER, "DELETE", "/api/checklist/{item}", 204);
    bare(Who.OWNER, "DELETE", "/api/custom-fields/{field}", 204);
    bare(Who.OWNER, "DELETE", "/api/labels/{label}", 204);
  }

  private void attachments() {
    Case image =
        add(
            Who.OWNER,
            "POST",
            "/api/cards/{card}/attachments",
            multipart("photo é.png", "image/png", png()),
            201);
    capture(image, "attachment", "/id");
    capture(image, "file", "/url");
    get(Who.OWNER, "/api/cards/{card}/attachments", 200);
    json(Who.OWNER, "PATCH", "/api/attachments/{attachment}", "{\"name\":\"renommé.png\"}", 200);
    get(Who.OWNER, "/api/attachments/{attachment}/content", 200);
    bare(Who.OWNER, "HEAD", "/api/attachments/{attachment}/content", 200);
    bare(Who.OWNER, "POST", "/api/attachments/{attachment}/content", 405);
    bare(Who.OWNER, "PATCH", "/api/attachments/{attachment}/content", 405);
    get(Who.OWNER, "/api/attachments/{attachment}/preview", 422);
    add(Who.OWNER, "POST", "/api/uploads", multipart("insert.png", "image/png", png()), 201);
    get(Who.NONE, "{file}", 200);
    bare(Who.NONE, "HEAD", "{file}", 200);
    add(
        Who.OWNER,
        "POST",
        "/api/cards/{card}/attachments",
        Body.declaredOnly("multipart/form-data; boundary=x", 106L * MIB),
        413);
    bare(Who.OWNER, "DELETE", "/api/attachments/{attachment}", 204);
  }

  private void notifications() {
    Case settled = get(Who.MEMBER, "/api/notifications/unread-count", 200);
    cases.set(
        cases.size() - 1,
        new Case(
            settled.label(),
            settled.who(),
            settled.method(),
            settled.path(),
            null,
            settled.expect(),
            null,
            settled.captures(),
            true));
    Case list = get(Who.MEMBER, "/api/notifications", 200);
    capture(list, "notification", "/items/0/id");
    capture(list, "second", "/items/1/id");
    bare(Who.MEMBER, "POST", "/api/notifications/{notification}/read", 200);
    bare(Who.MEMBER, "DELETE", "/api/notifications/{second}", 204);
    bare(Who.MEMBER, "POST", "/api/notifications/read-all", 200);
    get(Who.OWNER, "/api/push", 200);
    String endpoint = "https://fcm.googleapis.com/fcm/send/gw-compat-{run}";
    json(
        Who.OWNER,
        "POST",
        "/api/push/subscriptions",
        "{\"endpoint\":\""
            + endpoint
            + "\",\"keys\":{\"p256dh\":\""
            + p256dh()
            + "\",\"auth\":\"AAAAAAAAAAAAAAAAAAAAAA\"},\"device\":\"Miroir\"}",
        201);
    capture(get(Who.OWNER, "/api/push", 200), "device", "/devices/0/id");
    json(Who.OWNER, "POST", "/api/push/test", "{\"endpoint\":\"" + endpoint + "\"}", 0);
    json(
        Who.OWNER, "DELETE", "/api/push/subscriptions", "{\"endpoint\":\"" + endpoint + "\"}", 204);
    bare(Who.OWNER, "DELETE", "/api/push/devices/{device}", 0);
  }

  private void imports() {
    add(
        Who.OWNER,
        "POST",
        "/api/import/trello",
        multipart("export.json", "application/json", trelloExport()),
        201);
    Case boards = get(Who.OWNER, "/api/boards", 200);
    boards
        .captures()
        .add(
            new Capture(
                "imported",
                n ->
                    n.valueStream()
                        .filter(b -> "Import miroir".equals(b.at("/title").asString()))
                        .findFirst()
                        .map(b -> b.at("/id"))
                        .orElse(n.at("/absent"))));
    // Fichiers Trello : import-service sur la pile. L'export importé n'a aucune
    // pièce jointe : file vide, donc aucun appel à Trello ni à attachment ou board ; « {} » est
    // refusé
    // sur la forme des identifiants avant toute passe. La pile n'a de toute façon aucune sortie
    // réseau.
    get(Who.OWNER, "/api/boards/{imported}/trello-files", 200);
    json(Who.OWNER, "POST", "/api/boards/{imported}/trello-files/transfer", "{}", 400);
    bare(Who.OWNER, "POST", "/api/boards/{imported}/trello-files/retry", 200);
    bare(Who.OWNER, "DELETE", "/api/boards/{imported}/trello-files", 200);
    json(Who.OWNER, "POST", "/api/import/trello/check", "{}", 400);
    add(
        Who.OWNER,
        "POST",
        "/api/import/trello",
        Body.declaredOnly("multipart/form-data; boundary=x", 22L * MIB),
        413);
  }

  private void trash() {
    bare(Who.OWNER, "DELETE", "/api/cards/{card}", 204);
    get(Who.OWNER, "/api/boards/{board}/trash", 200);
    bare(Who.OWNER, "POST", "/api/trash/cards/{card}/restore", 200);
    bare(Who.OWNER, "DELETE", "/api/cards/{card}", 204);
    bare(Who.OWNER, "DELETE", "/api/trash/cards/{card}", 204);
    bare(Who.OWNER, "DELETE", "/api/lists/{list}", 204);
    bare(Who.OWNER, "POST", "/api/trash/lists/{list}/restore", 200);
    bare(Who.OWNER, "DELETE", "/api/lists/{list}", 204);
    bare(Who.OWNER, "DELETE", "/api/trash/lists/{list}", 204);
    bare(Who.OWNER, "DELETE", "/api/boards/{board}/members/{member}", 204);
    bare(Who.OWNER, "DELETE", "/api/boards/{board}", 204);
    get(Who.OWNER, "/api/trash/boards", 200);
    bare(Who.OWNER, "POST", "/api/trash/boards/{board}/restore", 200);
    bare(Who.OWNER, "DELETE", "/api/boards/{board}", 204);
    bare(Who.OWNER, "DELETE", "/api/trash/boards/{board}", 204);
  }

  private void errors() {
    capture(
        json(
            Who.OWNER,
            "POST",
            "/api/boards",
            "{\"title\":\"Erreurs\",\"withDefaults\":false}",
            201),
        "guarded",
        "/id");
    json(
        Who.OWNER,
        "POST",
        "/api/boards/{guarded}/members",
        "{\"email\":\"gw-member-{run}@exemple.test\"}",
        201);
    json(Who.OWNER, "POST", "/api/boards", "{\"title\":\"\"}", 400);
    json(Who.OWNER, "POST", "/api/boards", "{pas du json", 400);
    get(Who.NONE, "/api/boards", 401);
    get(Who.INVALID, "/api/boards/{guarded}", 401);
    bare(Who.MEMBER, "DELETE", "/api/boards/{guarded}", 403);
    get(Who.OUTSIDER, "/api/boards/{guarded}", 404);
    get(Who.OWNER, "/api/boards/999999999", 404);
    get(Who.OWNER, "/api/route-inconnue", 404);
    get(Who.OWNER, "/api/notificationsX", 404);
    get(Who.OWNER, "/api/boards/{guarded}/trello-files/x", 404);
    get(Who.OWNER, "/api/internal/imports/trello", 404);
    get(Who.OWNER, "/api/internal/x", 404);
    get(Who.OWNER, "/api/boards/", 404);
    bare(Who.OWNER, "HEAD", "/api/route-inconnue", 404);
    bare(Who.OWNER, "PUT", "/api/boards", 405);
    bare(Who.OWNER, "OPTIONS", "/api/notifications", 0);
    // Chemins encodés et chaînes de requête, relayés tels quels.
    get(Who.OWNER, "/api/boards/%31", 0);
    get(Who.OWNER, "/api/boards/{guarded}%2Fcards", 0);
    get(Who.OWNER, "/api/cards/[1]", 0);
    get(Who.OWNER, "/api/lists/%C3%A9", 0);
    get(Who.OWNER, "/api/boards/{guarded}/cards?labels[]=1&q=%C3%A9%2F+x", 0);
    get(Who.OWNER, "/api/boards/{guarded}/cards?q=%zz", 0);
    gap(GD1, Who.NONE, "GET", "/api/route-inconnue", null);
    gap(GD1, Who.NONE, "PUT", "/api/boards", null);
    gap(GD1, Who.INVALID, "GET", "/api/route-inconnue", null);
    gap(GD1, Who.NONE, "GET", "/api/boards/", null);
    gap(GD1, Who.NONE, "GET", "/api/internal/x", null);
    gap(GD1, Who.NONE, "POST", "/api/attachments/1/content", null);
    gap(GD1, Who.NONE, "POST", "/api/cards/1/archive", Body.json("{pas du json"));
    for (String character : new String[] {"\\", "^", "\"", "<", ">", "`"}) {
      gap(GD3, Who.OWNER, "GET", "/api/boards/a" + character + "b", null);
    }
    gap(GD4, Who.OWNER, "GET", "//api/boards", null);
    gap(GD4, Who.OWNER, "GET", "/x/../api/boards", null);
    // GD-5 (P-G1-8) : 401 d'une route protégée d'attachment-service, sans nosniff sans la gateway.
    gap(GD5, Who.NONE, "GET", "/api/cards/1/attachments", null);
    gap(GD5, Who.INVALID, "GET", "/api/attachments/1/content", null);
  }

  private static Body multipart(String filename, String mime, byte[] content) {
    String boundary = "gwmirrorboundary";
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      out.write(
          ("--"
                  + boundary
                  + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                  + filename
                  + "\"\r\nContent-Type: "
                  + mime
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.UTF_8));
      out.write(content);
      out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
      return new Body("multipart/form-data; boundary=" + boundary, out.toByteArray(), -1);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** PNG 1 x 1. */
  static byte[] png() {
    return Base64.getDecoder()
        .decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJ"
                + "RU5ErkJggg==");
  }

  private static byte[] trelloExport() {
    return ("{\"id\":\"67c2daa0d917700ff9aff530\",\"name\":\"Import miroir\",\"closed\":false,"
            + "\"prefs\":{\"background\":\"blue\"},\"members\":[],\"labels\":[],\"checklists\":[],"
            + "\"actions\":[],\"lists\":[{\"id\":\"67c2daa0c000000000000001\",\"name\":\"À faire\","
            + "\"pos\":1,\"closed\":false}],\"cards\":[{\"id\":\"67c2daa0d000000000000001\","
            + "\"idShort\":1,\"idList\":\"67c2daa0c000000000000001\",\"name\":\"Importée\","
            + "\"desc\":\"\",\"pos\":1,\"closed\":false,\"idLabels\":[],\"idMembers\":[],"
            + "\"attachments\":[]}]}")
        .getBytes(StandardCharsets.UTF_8);
  }

  /** Clé publique P-256 valide et jetable : aucun envoi (VAPID vide, aucune sortie réseau). */
  private static String p256dh() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
      generator.initialize(new ECGenParameterSpec("secp256r1"));
      ECPublicKey key = (ECPublicKey) generator.generateKeyPair().getPublic();
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      out.write(4);
      out.write(fixed(key.getW().getAffineX()));
      out.write(fixed(key.getW().getAffineY()));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    } catch (GeneralSecurityException | IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static byte[] fixed(BigInteger value) {
    byte[] raw = value.toByteArray();
    byte[] out = new byte[32];
    int length = Math.min(raw.length, 32);
    System.arraycopy(raw, raw.length - length, out, 32 - length, length);
    return out;
  }
}

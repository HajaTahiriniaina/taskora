package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.support.PhpOracle;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Corpus de miroir de T1 (A-ATT-17 point 1) : semé <b>par l'API Symfony</b> (téléversements réels),
 * rejoué contre {@code http://api:80} (Symfony) et {@code http://attachment:8080} avec le même
 * en-tête {@code Host}. Règles de comparaison : {@code x-tranches.T1.mirror} du contrat. Chaque cas
 * est soit comparé, soit rattaché à une divergence nommée de {@link #NAMED_DIVERGENCES} (aucune
 * autre).
 */
final class T1MirrorSeed {
  static final String HOST = "taskora.exemple.test";
  static final Set<String> NAMED_DIVERGENCES = Set.of("DV-9", "DV-10", "DV-11", "DV-12", "DV-13");

  /** En-têtes de transport hors comparaison. */
  static final Set<String> EXCLUDED =
      Set.of(
          "date",
          "server",
          "x-powered-by",
          "vary",
          "connection",
          "keep-alive",
          "transfer-encoding",
          "content-encoding",
          "x-taskora-backend");

  /** Cas du corpus ; {@code divergence} non nul : exclu de la comparaison, nommé. */
  record Case(
      String label, String method, String path, String as, String divergence, String... headers) {
    boolean compared() {
      return divergence == null;
    }
  }

  /** Pièce téléversée par Symfony. */
  record Seeded(int id, String key, String name) {}

  Account alice;
  Account eve;
  int card;
  Seeded png;
  Seeded pdf;
  Seeded svg;
  Seeded csv;

  static T1MirrorSeed seed() {
    T1MirrorSeed s = new T1MirrorSeed();
    s.alice = AttachmentCompatStack.register("Alice Miroir T1");
    s.eve = AttachmentCompatStack.register("Eve Miroir T1");
    s.card = AttachmentCompatStack.card(s.alice);
    s.png = s.upload("png.png", "image/png");
    s.pdf = s.upload("pdf-minimal.pdf", "application/pdf");
    s.svg = s.upload("image.svg", "image/svg+xml");
    s.csv = s.upload("donnees.csv", "text/csv");
    return s;
  }

  private Seeded upload(String corpusName, String mime) {
    Response r =
        as(SYMFONY, alice)
            .multiPart("file", PhpOracle.corpus(corpusName).toFile(), mime)
            .post("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).as("téléversement %s : %s", corpusName, r.asString()).isEqualTo(201);
    JsonNode b = AttachmentCompatStack.json(r);
    String key = KeyPattern.fromUrl(b.get("url").asString()).orElseThrow();
    return new Seeded(b.get("id").asInt(), key, b.get("name").asString());
  }

  /** Corpus complet. */
  List<Case> cases() {
    List<Case> c = new ArrayList<>();
    for (Seeded s : List.of(png, pdf, svg, csv)) {
      for (String m : List.of("GET", "HEAD")) {
        c.add(new Case(m + " /uploads " + s.name(), m, "/uploads/" + s.key(), null, null));
        c.add(
            new Case(
                m + " /uploads download " + s.name(),
                m,
                "/uploads/" + s.key() + "?download=1",
                null,
                null));
      }
    }
    c.add(new Case("download=abc", "GET", "/uploads/" + png.key() + "?download=abc", null, null));
    c.add(
        new Case(
            "clé absente",
            "GET",
            "/uploads/2026/12/0123456789abcdef0123456789abcdef/absent.pdf",
            null,
            null));
    c.add(
        new Case(
            "clé hors motif",
            "GET",
            "/uploads/2026/12/0123456789ABCDEF0123456789ABCDEF/x.pdf",
            null,
            null));
    c.add(new Case("listage", "GET", "/uploads/", null, null));
    c.add(new Case("%2F décodé", "GET", "/uploads/" + png.key().replace("/", "%2F"), null, null));
    for (String m : List.of("GET", "HEAD")) {
      c.add(
          new Case(
              m + " /content membre",
              m,
              "/api/attachments/" + png.id() + "/content",
              "alice",
              null));
      c.add(
          new Case(
              m + " /content non-membre",
              m,
              "/api/attachments/" + png.id() + "/content",
              "eve",
              null));
      c.add(
          new Case(
              m + " /content inexistant", m, "/api/attachments/999999999/content", "alice", null));
      c.add(
          new Case(
              m + " /content sans jeton",
              m,
              "/api/attachments/" + png.id() + "/content",
              null,
              null));
    }
    c.add(
        new Case(
            "/content jeton invalide",
            "GET",
            "/api/attachments/" + png.id() + "/content",
            "bad",
            null));
    c.add(
        new Case(
            "/content Range ignoré",
            "GET",
            "/api/attachments/" + png.id() + "/content",
            "alice",
            null,
            "Range: bytes=0-3"));
    for (String m : List.of("POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
      c.add(new Case("405 " + m, m, "/api/attachments/" + png.id() + "/content", "alice", null));
    }
    c.add(new Case("DV-12 abc", "GET", "/api/attachments/abc/content", "alice", "DV-12"));
    c.add(
        new Case(
            "DV-12 01", "GET", "/api/attachments/0" + png.id() + "/content", "alice", "DV-12"));
    c.add(new Case("DV-12 0", "GET", "/api/attachments/0/content", "alice", "DV-12"));
    return c;
  }

  private String symfonyPath(Case c) {
    String p = c.path();
    if ("local".equals(DRIVER) && p.startsWith("/uploads/")) {
      return "/index.php" + p;
    }
    return p;
  }

  private RequestSpecification spec(String base, Case c) {
    RequestSpecification s = as(base, null).header("Host", HOST);
    if ("alice".equals(c.as())) {
      s = s.header("Authorization", "Bearer " + alice.token());
    } else if ("eve".equals(c.as())) {
      s = s.header("Authorization", "Bearer " + eve.token());
    } else if ("bad".equals(c.as())) {
      s = s.header("Authorization", "Bearer abc.def.ghi");
    }
    for (String h : c.headers()) {
      int i = h.indexOf(':');
      s = s.header(h.substring(0, i), h.substring(i + 1).trim());
    }
    return s;
  }

  /** Joue le cas des deux côtés ; rend {symfony, attachment}. */
  Response[] play(Case c) {
    Response sf = spec(SYMFONY, c).request(c.method(), symfonyPath(c));
    Response at = spec(ATTACHMENT, c).request(c.method(), c.path());
    return new Response[] {sf, at};
  }

  private static final Pattern SIGNED =
      Pattern.compile("([?&])(X-Amz-(?:Signature|Date|Security-Token))=[^&]*");

  /** {@code Location} présignée sans signature, date ni jeton, et crédentiel sans date. */
  static String unsigned(String location) {
    if (location == null) {
      return null;
    }
    String s = SIGNED.matcher(location).replaceAll("$1$2=*");
    Matcher m = Pattern.compile("(X-Amz-Credential=[^&]*?)%2F\\d{8}%2F").matcher(s);
    return m.replaceAll("$1%2F*%2F");
  }

  /** Compare statut, en-têtes (sans casse ni ordre) et corps selon les règles du contrat. */
  static void assertSame(String label, Response sf, Response at) {
    assertThat(at.statusCode()).as("%s : statut", label).isEqualTo(sf.statusCode());
    Map<String, String> a = headers(sf);
    Map<String, String> b = headers(at);
    boolean error = sf.statusCode() >= 300;
    for (String h : EXCLUDED) {
      a.remove(h);
      b.remove(h);
    }
    if (error) {
      a.remove("content-length");
      b.remove("content-length");
    }
    if (a.containsKey("location")) {
      a.put("location", unsigned(a.get("location")));
      b.put("location", unsigned(b.get("location")));
    }
    assertThat(b).as("%s : en-têtes", label).isEqualTo(a);
    String sb = sf.asString();
    String ab = at.asString();
    if (sf.getHeader("Location") != null && sf.statusCode() >= 300 && sf.statusCode() < 400) {
      sb = sb.replace(escape(sf.getHeader("Location")), "{url}");
      ab = ab.replace(escape(at.getHeader("Location")), "{url}");
    }
    assertThat(ab).as("%s : corps", label).isEqualTo(sb);
  }

  private static String escape(String s) {
    return s.replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("'", "&#039;")
        .replace("<", "&lt;")
        .replace(">", "&gt;");
  }

  private static Map<String, String> headers(Response r) {
    Map<String, String> m = new LinkedHashMap<>();
    r.getHeaders().forEach(h -> m.put(h.getName().toLowerCase(Locale.ROOT), h.getValue()));
    return m;
  }

  static String decode(String s) {
    return URLDecoder.decode(s, StandardCharsets.UTF_8);
  }
}

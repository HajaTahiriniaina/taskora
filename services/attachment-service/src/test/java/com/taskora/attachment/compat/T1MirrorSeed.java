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
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    c.add(
        new Case(
            "405 POST avec requête",
            "POST",
            "/api/attachments/" + png.id() + "/content?a=1&b=2",
            "alice",
            null));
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

  /** Paramètres présignés hors comparaison ({@code components.headers.PresignedLocation}). */
  private static final Set<String> NOT_COMPARED =
      Set.of(
          "X-Amz-Signature",
          "X-Amz-Date",
          "X-Amz-Credential",
          "X-Amz-Content-Sha256",
          "X-Amz-Security-Token");

  /**
   * Compare statut, en-têtes (sans casse ni ordre) et corps selon les règles du contrat. La {@code
   * Location} d'un 302 (URL présignée) est comparée de façon structurée ; celle d'un 301, octet
   * pour octet. {@code Content-Type} : seuls les espaces autour de {@code ;} sont ignorés (DV-14).
   */
  static void assertSame(String label, Response sf, Response at) {
    assertSame(
        label,
        sf,
        at,
        java.util.function.UnaryOperator.identity(),
        java.util.function.UnaryOperator.identity());
  }

  /**
   * Comme {@link #assertSame(String, Response, Response)}, le corps de chaque côté étant d'abord
   * normalisé (par exemple l'identifiant de la carte jumelle remplacé par un jeton) ; tout le reste
   * du corps, statut et en-têtes restent comparés à l'identique.
   */
  static void assertSame(
      String label,
      Response sf,
      Response at,
      java.util.function.UnaryOperator<String> sfBody,
      java.util.function.UnaryOperator<String> atBody) {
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
    a.computeIfPresent("content-type", (k, v) -> withoutParameterSpaces(v));
    b.computeIfPresent("content-type", (k, v) -> withoutParameterSpaces(v));
    if (sf.statusCode() == 302) {
      String expected = a.remove("location");
      String actual = b.remove("location");
      assertThat(expected != null).as("%s : Location de Symfony", label).isTrue();
      assertThat(actual != null).as("%s : Location d'attachment", label).isTrue();
      assertSamePresigned(label, expected, actual);
    }
    assertThat(b).as("%s : en-têtes", label).isEqualTo(a);
    String sb = sfBody.apply(sf.asString());
    String ab = atBody.apply(at.asString());
    if (sf.getHeader("Location") != null && sf.statusCode() >= 300 && sf.statusCode() < 400) {
      sb = sb.replace(escape(sf.getHeader("Location")), "{url}");
      ab = ab.replace(escape(at.getHeader("Location")), "{url}");
    }
    assertThat(ab).as("%s : corps", label).isEqualTo(sb);
  }

  private static String withoutParameterSpaces(String contentType) {
    return contentType.replaceAll("[ \t]*;[ \t]*", ";");
  }

  /**
   * URL présignées : schéma, autorité et chemin bruts égaux ; paramètres décodés comparés sans
   * ordre, sans doublon ni paramètre propre à un côté ; signature, date, jeton et empreinte hors
   * comparaison ; du crédentiel, la date et l'identifiant de clé sont ignorés (chaque service a la
   * sienne), l'identifiant d'attachment devant être non vide. Aucun message ne cite l'URL ni la
   * signature.
   */
  private static void assertSamePresigned(String label, String expected, String actual) {
    URI sf = URI.create(expected);
    URI at = URI.create(actual);
    assertThat(at.getScheme()).as("%s : schéma", label).isEqualTo(sf.getScheme());
    assertThat(at.getRawAuthority()).as("%s : autorité", label).isEqualTo(sf.getRawAuthority());
    assertThat(at.getRawPath()).as("%s : chemin brut", label).isEqualTo(sf.getRawPath());
    assertThat(at.getRawFragment() == null && sf.getRawFragment() == null)
        .as("%s : aucun fragment", label)
        .isTrue();
    Map<String, String> a = parameters(label + " (Symfony)", sf);
    Map<String, String> b = parameters(label + " (attachment)", at);
    for (String required : List.of("X-Amz-Signature", "X-Amz-Date", "X-Amz-Credential")) {
      assertThat(b.containsKey(required))
          .as("%s : %s présent côté attachment", label, required)
          .isTrue();
    }
    for (Map<String, String> side : List.of(a, b)) {
      if (side.containsKey("X-Amz-Content-Sha256")) {
        assertThat(side.get("X-Amz-Content-Sha256"))
            .as("%s : X-Amz-Content-Sha256", label)
            .isEqualTo("UNSIGNED-PAYLOAD");
      }
    }
    assertThat(a.containsKey("X-Amz-Credential"))
        .as("%s : X-Amz-Credential présent côté Symfony", label)
        .isTrue();
    assertThat(scope(label, b.get("X-Amz-Credential")))
        .as("%s : portée du crédentiel", label)
        .isEqualTo(scope(label, a.get("X-Amz-Credential")));
    assertThat(b.get("X-Amz-Credential").split("/", -1)[0])
        .as("%s : identifiant de clé d'attachment", label)
        .isNotBlank();
    a.keySet().removeAll(NOT_COMPARED);
    b.keySet().removeAll(NOT_COMPARED);
    assertThat(b).as("%s : paramètres de Location", label).isEqualTo(a);
  }

  /** Paramètres décodés (séquences {@code %XX} seulement), doublon refusé. */
  private static Map<String, String> parameters(String label, URI uri) {
    assertThat(uri.getRawQuery() != null).as("%s : chaîne de requête", label).isTrue();
    Map<String, String> out = new LinkedHashMap<>();
    for (String pair : uri.getRawQuery().split("&", -1)) {
      int eq = pair.indexOf('=');
      assertThat(eq > 0).as("%s : paramètre de la forme nom=valeur", label).isTrue();
      String name = percentDecode(pair.substring(0, eq));
      boolean first = out.put(name, percentDecode(pair.substring(eq + 1))) == null;
      assertThat(first).as("%s : paramètre %s en double", label, name).isTrue();
    }
    return out;
  }

  private static String percentDecode(String s) {
    return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
  }

  /** Crédentiel {@code identifiant/date/région/s3/aws4_request}, sans l'identifiant ni la date. */
  private static List<String> scope(String label, String credential) {
    String[] parts = credential.split("/", -1);
    assertThat(parts.length).as("%s : parties du crédentiel", label).isEqualTo(5);
    assertThat(parts[1].matches("\\d{8}")).as("%s : date du crédentiel", label).isTrue();
    assertThat(parts[3]).as("%s : service", label).isEqualTo("s3");
    assertThat(parts[4]).as("%s : terminaison", label).isEqualTo("aws4_request");
    return List.of(parts[2], parts[3], parts[4]);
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
}

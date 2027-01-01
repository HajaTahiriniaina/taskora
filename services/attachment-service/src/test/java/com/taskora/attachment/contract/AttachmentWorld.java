package com.taskora.attachment.contract;

import static io.restassured.RestAssured.given;

import io.restassured.specification.RequestSpecification;
import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ce que les corpus voient d'un amont : son adresse, les jetons, la base, le stockage. Symfony à
 * l'enregistrement, attachment-service seul au rejeu ; la normalisation est la même des deux côtés.
 */
record AttachmentWorld(
    String base,
    String driver,
    String uploadsPrefix,
    String secret,
    Map<String, String> tokens,
    JsonNode ids,
    Connection db,
    Store store) {

  /** Objets du stockage, par clé relative. */
  interface Store {
    boolean exists(String key);

    byte[] read(String key);

    /** Type, politique de cache et chiffrement d'un objet S3 ; vide pour le pilote local. */
    Map<String, String> options(String key);

    void write(String key, byte[] bytes, Map<String, String> options);
  }

  private static final Pattern HEX =
      Pattern.compile("(\\d{4})(\\\\?/)(\\d{2})(\\\\?/)[0-9a-f]{32}");

  /** Mois des clés à l'enregistrement ; celui du passage lui est ramené, aucun autre. */
  private static final YearMonth RECORDED = YearMonth.of(2026, 12);

  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final YearMonth STARTED = YearMonth.now(PARIS);
  private static final Pattern S3_AUTHORITY =
      Pattern.compile("https?://(?:s3|localhost|127\\.0\\.0\\.1)(?::\\d+)?/taskora-ci/");
  static final String HOST = "taskora.exemple.test";

  RequestSpecification as(String who) {
    RequestSpecification spec =
        given()
            .baseUri(base)
            .urlEncodingEnabled(false)
            .redirects()
            .follow(false)
            .header("Host", HOST);
    if (who == null) {
      return spec;
    }
    String token = tokens.getOrDefault(who, "abc.def.ghi");
    return spec.header("Authorization", "Bearer " + token);
  }

  String id(String name) {
    return ids.get(name).asString();
  }

  static String hexless(String s) {
    return HEX.matcher(s)
        .replaceAll(key -> {
          YearMonth month =
              YearMonth.of(Integer.parseInt(key.group(1)), Integer.parseInt(key.group(3)));
          if (month.equals(STARTED) || month.equals(YearMonth.now(PARIS))) {
            month = RECORDED;
          }
          return Matcher.quoteReplacement(
              "%04d%s%02d%s{aléa}"
                  .formatted(month.getYear(), key.group(2), month.getMonthValue(), key.group(4)));
        });
  }

  /**
   * URL présignée : autorité de l'émulateur, signature, date et crédentiel retirés, paramètres
   * triés (mêmes règles que le miroir de T1).
   */
  static String presigned(String url) {
    Matcher m = S3_AUTHORITY.matcher(url);
    if (!m.lookingAt()) {
      return url;
    }
    String rest = url.substring(m.end());
    int q = rest.indexOf('?');
    if (q < 0) {
      return "{s3}/" + rest;
    }
    Map<String, String> parameters = new TreeMap<>();
    for (String pair : rest.substring(q + 1).split("&")) {
      int eq = pair.indexOf('=');
      parameters.put(
          URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
          URLDecoder.decode(pair.substring(eq + 1).replace("+", "%2B"), StandardCharsets.UTF_8));
    }
    for (String volatileName :
        List.of(
            "X-Amz-Signature",
            "X-Amz-Date",
            "X-Amz-Credential",
            "X-Amz-Content-Sha256",
            "X-Amz-Security-Token")) {
      parameters.remove(volatileName);
    }
    return "{s3}/" + rest.substring(0, q) + " " + parameters;
  }

  /** Réponse complète, redirections présignées et dates de fichier normalisées. */
  ObjectNode reply(io.restassured.response.Response r) {
    ObjectNode out = Golden.reply(r);
    ObjectNode headers = (ObjectNode) out.get("headers");
    if (headers.has("last-modified")) {
      headers.put("last-modified", "{date}");
    }
    if (headers.has("etag")) {
      headers.put("etag", "{etag}");
    }
    if (r.statusCode() >= 300 && r.statusCode() < 400 && headers.has("location")) {
      String location = r.getHeader("Location");
      headers.put("location", presigned(location));
      if (out.get("body").isString()) {
        String escaped =
            location
                .replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("'", "&#039;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
        out.put("body", out.get("body").asString().replace(escaped, "{url}"));
      }
    }
    return out;
  }

  /** Dimensions de l'image d'un objet, « illisible » sinon. */
  String dimensions(String key) {
    try (ImageInputStream in =
        ImageIO.createImageInputStream(new ByteArrayInputStream(store.read(key)))) {
      var readers = ImageIO.getImageReaders(in);
      if (readers.hasNext()) {
        var reader = readers.next();
        reader.setInput(in);
        return reader.getWidth(0) + "x" + reader.getHeight(0);
      }
      byte[] b = store.read(key);
      if (b.length > 30 && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
        return webp(b);
      }
      return "illisible";
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static String webp(byte[] b) {
    String chunk = new String(b, 12, 4, StandardCharsets.US_ASCII);
    return switch (chunk) {
      case "VP8 " -> (le(b, 26, 2) & 0x3fff) + "x" + (le(b, 28, 2) & 0x3fff);
      case "VP8X" -> (le(b, 24, 3) + 1) + "x" + (le(b, 27, 3) + 1);
      case "VP8L" -> {
        long bits = le(b, 21, 4);
        yield ((bits & 0x3fff) + 1) + "x" + (((bits >> 14) & 0x3fff) + 1);
      }
      default -> "webp";
    };
  }

  private static long le(byte[] b, int at, int length) {
    long v = 0;
    for (int i = length - 1; i >= 0; i--) {
      v = v << 8 | (b[at + i] & 0xff);
    }
    return v;
  }

  void sql(String statement) throws SQLException {
    try (Statement s = db.createStatement()) {
      s.execute(statement);
    }
  }

  List<String[]> rows(String query) throws SQLException {
    try (Statement s = db.createStatement();
        ResultSet rs = s.executeQuery(query)) {
      List<String[]> out = new ArrayList<>();
      while (rs.next()) {
        String[] row = new String[rs.getMetaData().getColumnCount()];
        for (int i = 0; i < row.length; i++) {
          row[i] = rs.getString(i + 1);
        }
        out.add(row);
      }
      return out;
    }
  }
}

package com.taskora.imports.contract;

import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.obj;

import com.taskora.imports.support.Exports;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Cas de SC-IMPORT-019, repris du miroir de T1 (mêmes fichiers, mêmes statuts attendus). */
final class ImportCases {

  static final String NOT_AN_EXPORT = "Ce fichier n'est pas un export JSON de tableau Trello.";
  static final String INVALID_JSON = "JSON invalide.";
  private static final String MISSING = "Fichier manquant ou trop volumineux (20 Mo max).";
  private static final String TOO_BIG = "Fichier trop volumineux (20 Mo max).";
  private static final String MALFORMED =
      "Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.";
  static final int LARGE_CARDS = 5000;

  enum Route {
    IMPORT,
    CHECK,
    NO_FILE
  }

  /**
   * Un cas. {@code divergence} nulle : comparé à l'identique ; sinon les deux statuts attendus
   * diffèrent de la façon nommée. {@code error} : message d'import-service quand il refuse.
   */
  record Case(
      String label,
      Route route,
      Supplier<byte[]> body,
      int symfony,
      int service,
      String error,
      String divergence) {
    boolean compared() {
      return divergence == null;
    }

    Case on(Route other) {
      return new Case(label, other, body, symfony, service, error, divergence);
    }

    @Override
    public String toString() {
      return label;
    }
  }

  private static Case same(String label, Supplier<byte[]> body) {
    return new Case(label, Route.IMPORT, body, 201, 201, null, null);
  }

  private static Case refused(String label, Route route, Supplier<byte[]> body, String error) {
    return new Case(label, route, body, 400, 400, error, null);
  }

  private static Case differs(
      String divergence,
      String label,
      Supplier<byte[]> body,
      int symfony,
      int service,
      String error) {
    return new Case(label, Route.IMPORT, body, symfony, service, error, divergence);
  }

  static List<Case> corpus() {
    List<Case> out = new ArrayList<>();
    for (String name : List.of("reference", "edge", "numbering-248")) {
      out.add(same(name, () -> resource(name)));
    }
    out.add(same("large-5000", ImportCases::large));
    out.add(same("tableau vide", () -> text("{\"name\":\"Vide\",\"lists\":[],\"cards\":[]}")));
    out.add(
        same(
            "cards et lists en objets vides",
            () -> text("{\"name\":\"Objets\",\"lists\":{},\"cards\":{}}")));
    out.add(same("shortLink hors motif", ImportCases::oddShortLink));

    out.add(refused("pas du JSON", Route.IMPORT, () -> text("pas du json"), INVALID_JSON));
    out.add(refused("scalaire", Route.IMPORT, () -> text("3"), INVALID_JSON));
    out.add(
        refused(
            "demi-codet isolé",
            Route.IMPORT,
            () -> text("{\"name\":\"\\ud800\",\"lists\":[],\"cards\":[]}"),
            INVALID_JSON));
    out.add(refused("tableau JSON vide", Route.IMPORT, () -> text("[]"), NOT_AN_EXPORT));
    out.add(
        refused(
            "sans lists",
            Route.IMPORT,
            () -> text("{\"name\":\"x\",\"cards\":[]}"),
            NOT_AN_EXPORT));
    out.add(refused("champ file absent", Route.NO_FILE, () -> text("{}"), MISSING));
    out.add(
        refused(
            "20 Mio et un octet",
            Route.IMPORT,
            () -> Exports.padded(Exports.export("Gros"), 20 * Exports.MIB + 1),
            TOO_BIG));
    out.add(
        refused(
            "check mal formé",
            Route.CHECK,
            () -> text("{\"key\":\"x\",\"token\":\"y\"}"),
            MALFORMED));
    out.add(refused("check corps vide", Route.CHECK, () -> new byte[0], MALFORMED));

    // La base accepte « Array » en titre : PHP n'émet qu'un avertissement (oracle).
    out.add(
        differs(
            "EI2", "ei2-name-array", () -> resource("ei2-name-array"), 201, 400, NOT_AN_EXPORT));
    out.add(
        differs(
            "EI2", "ei2-due-invalid", () -> resource("ei2-due-invalid"), 500, 400, NOT_AN_EXPORT));
    out.add(
        differs(
            "EI3",
            "ei3-duplicate-idshort",
            () -> resource("ei3-duplicate-idshort"),
            500,
            201,
            null));
    out.add(
        differs(
            "ID3",
            "id3-idshort-text",
            () -> resource("id3-idshort-text"),
            201,
            400,
            NOT_AN_EXPORT));
    out.add(
        differs("ID3", "date relative", () -> oneCard("due", "tomorrow"), 201, 400, NOT_AN_EXPORT));
    out.add(
        differs(
                "ID4",
                "check de plus de 64 Kio",
                () ->
                    text(
                        "{\"key\":\"x\",\"token\":\"y\",\"remplissage\":\""
                            + "a".repeat(64 * 1024)
                            + "\"}"),
                400,
                400,
                INVALID_JSON)
            .on(Route.CHECK));
    out.add(
        differs(
            "ID5",
            "bytes hors INT",
            () -> {
              Map<String, Object> export = Exports.oneCard();
              card(export)
                  .put("attachments", arr(Exports.upload(Exports.MEMBER_ID, 3_000_000_000L)));
              return Exports.bytes(export);
            },
            500,
            400,
            NOT_AN_EXPORT));
    out.add(
        differs("ID6", "idShort \"7\"", () -> oneCard("idShort", "7"), 201, 400, NOT_AN_EXPORT));
    out.add(differs("ID6", "pos \"7\"", () -> oneCard("pos", "7"), 201, 400, NOT_AN_EXPORT));
    out.add(differs("ID7", "pos au-delà d'un double", ImportCases::finePositions, 201, 201, null));
    out.add(differs("ID1", "homonymes", ImportCases::homonym, 201, 201, null));
    return List.copyOf(out);
  }

  // ---- Exports

  static byte[] resource(String name) {
    try (InputStream in =
        ImportCases.class.getResourceAsStream("/php-oracle/exports/" + name + ".json")) {
      return Objects.requireNonNull(in, name).readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static byte[] text(String json) {
    return json.getBytes(StandardCharsets.UTF_8);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> card(Map<String, Object> export) {
    return (Map<String, Object>) Exports.array(export, "cards").getFirst();
  }

  private static byte[] oneCard(String field, Object value) {
    Map<String, Object> export = Exports.oneCard();
    card(export).put(field, value);
    return Exports.bytes(export);
  }

  private static byte[] oddShortLink() {
    Map<String, Object> export = Exports.oneCard();
    card(export).put("shortLink", "court");
    card(export).put("desc", "https://trello.com/c/court et https://trello.com/c/Abcdefgh/x");
    return Exports.bytes(export);
  }

  /** Deux positions égales en {@code double}, différentes en décimal. */
  private static byte[] finePositions() {
    String card = "{\"id\":\"%s\",\"idList\":\"l\",\"name\":\"%s\",\"idShort\":%d,\"pos\":%s}";
    return text(
        "{\"name\":\"Positions\",\"lists\":[{\"id\":\"l\",\"name\":\"L\",\"pos\":1}],\"cards\":["
            + card.formatted(Exports.CARD_ID, "A", 1, "1.00000000000000000001")
            + ","
            + card.formatted(Exports.MEMBER_ID, "B", 2, "1.00000000000000000000")
            + "]}");
  }

  private static byte[] homonym() {
    Map<String, Object> export = Exports.oneCard();
    Exports.array(export, "members").add(obj("id", "m1", "fullName", "Bob Lemoine"));
    card(export).put("idMembers", arr("m1"));
    return Exports.bytes(export);
  }

  private static String hex(String prefix, int i) {
    return prefix + String.format("%0" + (24 - prefix.length()) + "x", i);
  }

  /**
   * 5 000 cartes : 8 listes dont une fermée, étiquettes, cartes archivées, checklists,
   * commentaires, historique, assignations, liens internes et fichiers déposés.
   */
  static byte[] large() {
    Map<String, Object> export = Exports.export("Grand tableau — 5 000 cartes");
    Exports.array(export, "lists").clear();
    for (int i = 0; i < 8; i++) {
      Exports.array(export, "lists")
          .add(obj("id", "list" + i, "name", "Liste " + i, "pos", 8 - i, "closed", i == 7));
    }
    for (int i = 0; i < 6; i++) {
      Exports.array(export, "labels")
          .add(obj("id", "lab" + i, "name", "Étiquette " + i, "color", i % 2 == 0 ? "red" : "sky"));
    }
    Exports.array(export, "members").add(obj("id", "m1", "fullName", "Bob Lemoine"));
    Exports.array(export, "members").add(obj("id", "m2", "fullName", "Zoë NOBODY"));
    Exports.array(export, "members").add(obj("id", "m3", "fullName", "Inconnu Tiers"));
    for (int i = 1; i <= LARGE_CARDS; i++) {
      // Les 8 premiers hexadécimaux sont la date de création (septembre 2020).
      String id = String.format("%08x%016x", 0x5f500000 + i, i);
      Map<String, Object> card =
          obj(
              "id",
              id,
              "idList",
              "list" + (i % 8),
              "idShort",
              i,
              "name",
              "Carte " + i + " — é",
              "pos",
              i,
              "shortLink",
              String.format("Sl%06d", i),
              "idLabels",
              arr("lab" + (i % 6)),
              "attachments",
              arr());
      if (i % 3 == 0) {
        card.put("desc", "Voir https://trello.com/c/" + String.format("Sl%06d", i - 1) + "/x.");
      }
      if (i % 7 == 0) {
        card.put("idMembers", arr("m1", "m2", "m3"));
      }
      if (i % 11 == 0) {
        card.put("due", "2026-03-01T10:00:00.000Z");
        card.put("dueComplete", i % 22 == 0);
      }
      if (i % 13 == 0) {
        card.put("closed", true);
        card.put("dateLastActivity", "2025-07-01T00:00:00.000Z");
      }
      if (i % 100 == 0) {
        card.put(
            "attachments",
            arr(
                obj(
                    "id",
                    hex("a", i),
                    "name",
                    "f" + i + ".pdf",
                    "bytes",
                    1000 + i,
                    "isUpload",
                    true,
                    "date",
                    "2025-02-02T09:00:00.000Z",
                    "idMember",
                    "m1",
                    "url",
                    "https://trello.com/1/cards/"
                        + id
                        + "/attachments/"
                        + hex("a", i)
                        + "/download/f.pdf")));
      }
      Exports.array(export, "cards").add(card);
      if (i % 10 == 0) {
        Exports.array(export, "checklists").add(Exports.checklist(id, 5));
        Exports.array(export, "actions")
            .add(
                obj(
                    "type",
                    "commentCard",
                    "date",
                    "2025-05-05T05:05:05.000Z",
                    "idMemberCreator",
                    i % 20 == 0 ? "m1" : "m3",
                    "data",
                    obj("card", obj("id", id), "text", "https://trello.com/c/Sl000001 " + i)));
      }
      if (i % 20 == 0) {
        Exports.array(export, "actions")
            .add(
                obj(
                    "type", "updateCard",
                    "date", "2025-04-04T04:04:04.000Z",
                    "idMemberCreator", "m2",
                    "data",
                        obj(
                            "card", obj("id", id),
                            "listBefore", obj("name", "Liste 0"),
                            "listAfter", obj("name", "Liste 1"))));
      }
    }
    return Exports.bytes(export);
  }

  private ImportCases() {}
}

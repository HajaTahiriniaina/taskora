package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.domain.model.DetectedContent;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.StorageKeyFactory;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Base des tests web de T2 : {@link T1WebTestBase} (service complet, MariaDB, compteurs SQL,
 * enregistreur du stockage) et les envois multipart, JSON et suppression authentifiés. Chaque
 * classe concrète déclare un seul {@code @DynamicPropertySource} qui appelle {@code configure} avec
 * {@code localDriver()} ou {@code s3Driver(false)}.
 */
public abstract class T2WebTestBase extends T1WebTestBase {
  public static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";
  public static final String MISSING_FILE =
      "{\"error\":\"Fichier manquant ou trop volumineux (100 Mo max).\"}";
  public static final String INTERNAL = "{\"error\":\"Erreur interne du serveur.\"}";
  public static final String NOT_AUTHOR =
      "{\"error\":\"Seul l\\u2019auteur de la pi\\u00e8ce jointe ou un administrateur du tableau"
          + " peut la modifier.\"}";
  public static final String REQUIRED =
      "{\"error\":\"Le champ \\u0022name\\u0022 est obligatoire.\"}";
  public static final String INVALID_JSON = "{\"error\":\"JSON invalide.\"}";
  public static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final Pattern URL =
      Pattern.compile("^/uploads/(\\d{4}/\\d{2}/[0-9a-f]{32}/[^/]+)$");

  /** Pilote du test ({@code local} ou {@code s3}). */
  protected abstract T2Storage storage();

  protected static String attachmentsOf(int cardId) {
    return "/api/cards/" + cardId + "/attachments";
  }

  protected static String attachment(Object id) {
    return "/api/attachments/" + id;
  }

  /** {@code POST} d'un fichier sur une carte. */
  protected Resp postFile(int user, int cardId, String filename, String mime, byte[] bytes) {
    return T2Http.multipart(
        port,
        attachmentsOf(cardId),
        T2Data.token(user),
        List.of(Part.file("file", filename, mime, bytes)));
  }

  /** {@code POST /api/uploads} d'un fichier. */
  protected Resp postUpload(int user, String filename, String mime, byte[] bytes) {
    return T2Http.multipart(
        port,
        "/api/uploads",
        T2Data.token(user),
        List.of(Part.file("file", filename, mime, bytes)));
  }

  protected Resp patch(int user, Object id, String json) {
    return T2Http.patchJson(port, attachment(id), T2Data.token(user), json);
  }

  protected Resp deleteAs(int user, Object id) {
    return T2Http.delete(port, attachment(id), T2Data.token(user));
  }

  protected Resp listAs(int user, int cardId) {
    return T2Http.body(port, "GET", attachmentsOf(cardId), T2Data.token(user), null, new byte[0]);
  }

  /** Clé de stockage d'un {@code url} de réponse ({@code /uploads/<clé>}). */
  protected static String keyOf(String url) {
    Matcher m = URL.matcher(url);
    assertThat(m.matches()).as("url %s", url).isTrue();
    return m.group(1);
  }

  /** Mois de Paris au moment de l'appel (le test accepte le mois précédent en bordure de mois). */
  protected static YearMonth monthNow() {
    return YearMonth.now(Clock.system(PARIS));
  }

  /** Octets d'un texte ASCII. */
  protected static byte[] ascii(String s) {
    return s.getBytes(StandardCharsets.US_ASCII);
  }

  /** Corps JSON des erreurs : en-têtes communs. */
  protected static void assertJsonError(Resp r, int status, String body) {
    assertThat(r.status()).isEqualTo(status);
    assertThat(r.text()).isEqualTo(body);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
  }

  /**
   * Contrôle qu'une réponse {@code 201} décrit bien l'objet que {@code StorageKeyFactory} (T0,
   * validée par l'oracle PHP) construit pour le nom <b>déjà réduit</b> {@code reducedName}, le type
   * et le drapeau {@code image} rendus et la partie aléatoire de l'URL (le mois de Paris peut être
   * celui d'avant en bordure de mois).
   *
   * @return clé de stockage
   */
  protected static String assertStoredAs(tools.jackson.databind.JsonNode body, String reducedName) {
    String key = keyOf(body.get("url").asString());
    String hex = key.substring(8, 40);
    boolean image = body.get("image").asBoolean();
    DetectedContent content =
        DetectedContent.of(
            body.get("mime").asString(),
            image ? Optional.of(new ImageDimensions(1, 1, 0)) : Optional.empty());
    YearMonth now = monthNow();
    List<String> keys = new java.util.ArrayList<>();
    for (YearMonth month : List.of(now, now.minusMonths(1))) {
      StorageKeyFactory.NewObject o =
          StorageKeyFactory.create(reducedName, content, hex, month, new IcuAsciiSlugger());
      keys.add(o.key());
      if (o.key().equals(key)) {
        assertThat(body.get("name").asString()).isEqualTo(o.name());
        assertThat(image).isEqualTo(o.image());
        return key;
      }
    }
    assertThat(key).as("clé attendue du nom « %s »", reducedName).isIn(keys);
    return key;
  }
}

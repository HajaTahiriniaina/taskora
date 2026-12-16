package com.taskora.attachment.support;

import com.taskora.attachment.domain.model.TemporaryFileLayout;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Données de T3 : pièces jointes à aperçu sur le monde de {@link T2Data#world()}, corps exacts du
 * contrat ({@code json_encode}, options 15), corpus et fichiers temporaires.
 */
public final class T3Data {
  public static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";
  public static final String TRASH =
      "{\"error\":\"Cet \\u00e9l\\u00e9ment est dans la corbeille.\"}";
  public static final String INTERNAL = "{\"error\":\"Erreur interne du serveur.\"}";
  public static final String UNSUPPORTED =
      "{\"error\":\"Aucun aper\\u00e7u PDF pour ce type de fichier.\"}";
  public static final String CONVERSION_FAILED =
      "{\"error\":\"La conversion du document a \\u00e9chou\\u00e9. T\\u00e9l\\u00e9chargez-le pour"
          + " l\\u2019ouvrir.\"}";
  public static final String KEY_REGEX = "^\\d{4}/\\d{2}/[a-f0-9]{32}/apercu\\.pdf$";

  private static final AtomicInteger IDS = new AtomicInteger(9600);

  private T3Data() {}

  /** Pièce jointe créée : identifiant et clé de l'original. */
  public record Doc(int id, String key) {
    /** Chemin de l'aperçu. */
    public String preview() {
      return path(id);
    }
  }

  /** Chemin {@code /api/attachments/{id}/preview}. */
  public static String path(Object id) {
    return "/api/attachments/" + id + "/preview";
  }

  /** Corps {@code 200} exact pour une clé ASCII. */
  public static String body(String previewKey) {
    return "{\"url\":\"\\/uploads\\/" + previewKey.replace("/", "\\/") + "\"}";
  }

  /** Ligne et objet : clé neuve finissant par {@code keyName}. */
  public static Doc doc(
      T1Data.Store store, int card, String name, String keyName, String previewKey, byte[] bytes) {
    String key = T1Data.key(keyName);
    store.put(key, bytes);
    return row(card, name, key, previewKey);
  }

  /** Document de la carte normale d'Alice, sans aperçu. */
  public static Doc doc(T1Data.Store store, String name, byte[] bytes) {
    return doc(store, T2Data.CARD, name, "original" + suffix(name), null, bytes);
  }

  private static String suffix(String name) {
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(dot);
  }

  /** Ligne seule (aucun objet écrit). */
  public static Doc row(int card, String name, String key, String previewKey) {
    int id = IDS.incrementAndGet();
    T2Data.attachmentBy(id, card, name, key, T2Data.ALICE, null, previewKey);
    return new Doc(id, key);
  }

  /** {@code preview_key} de la ligne. */
  public static String previewKey(int id) {
    return (String) T2Data.row(id).get("preview_key");
  }

  /** Pose {@code preview_key} par le compte root. */
  public static void setPreviewKey(int id, String key) {
    AttachmentDatabase.rootExecute(
        java.util.List.of(
            "UPDATE taskora.attachment SET preview_key = '" + key + "' WHERE id = " + id));
  }

  /** Octets d'un fichier du corpus. */
  public static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * ODT minimal que LibreOffice sait ouvrir (le {@code texte.odt} du corpus ne sert qu'à la
   * détection de type : Gotenberg le refuse en 500).
   */
  public static byte[] odt() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      entry(zip, "mimetype", "application/vnd.oasis.opendocument.text");
      entry(
          zip,
          "content.xml",
          "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content"
              + " xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
              + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\""
              + " office:version=\"1.2\"><office:body><office:text><text:p>Apercu T3</text:p>"
              + "</office:text></office:body></office:document-content>");
      entry(
          zip,
          "META-INF/manifest.xml",
          "<?xml version=\"1.0\" encoding=\"UTF-8\"?><manifest:manifest"
              + " xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\""
              + " manifest:version=\"1.2\"><manifest:file-entry manifest:full-path=\"/\""
              + " manifest:media-type=\"application/vnd.oasis.opendocument.text\"/>"
              + "<manifest:file-entry manifest:full-path=\"content.xml\""
              + " manifest:media-type=\"text/xml\"/></manifest:manifest>");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }

  private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(text.getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }

  /** Fichiers présents dans le dossier temporaire du service (A-ATT-24 point 3). */
  public static Set<String> temporaryFiles() {
    Path dir = Path.of(System.getProperty("java.io.tmpdir"), TemporaryFileLayout.DIRECTORY);
    Set<String> out = new TreeSet<>();
    if (!Files.isDirectory(dir)) {
      return out;
    }
    try (Stream<Path> files = Files.list(dir)) {
      files.forEach(p -> out.add(p.getFileName().toString()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out;
  }
}

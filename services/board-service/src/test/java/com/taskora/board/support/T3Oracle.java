package com.taskora.board.support;

import com.taskora.board.domain.model.CustomFieldOptions;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture de l'oracle PHP de T3 ({@code src/test/resources/php-oracle/}, généré par {@code
 * generate.sh} depuis l'image {@code api}, jamais écrit à la main ; les tests ne relancent jamais
 * PHP). {@code t3-values.json} : pour chaque entrée du corpus, statut ({@code set}, {@code clear},
 * {@code 400:<message>}, {@code 500:<classe>}), octets stockés par Doctrine, valeur affichée et
 * {@code activity.data}. {@code t3-options.json} : options nettoyées par {@code cleanOptions}
 * (identifiants générés remplacés par {@code <generated>}).
 */
public final class T3Oracle {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Répertoire de l'oracle dans le module (pour les contrôles d'empreinte). */
  public static final Path DIR = Path.of("src/test/resources/php-oracle");

  /** Remplaçant d'un identifiant d'option généré. */
  public static final String GENERATED = "<generated>";

  private T3Oracle() {}

  /**
   * Entrée de {@code t3-values.json}.
   *
   * @param id identifiant stable du corpus ({@code num-001}…)
   * @param type type du champ
   * @param body corps brut de la requête
   * @param status statut de Symfony
   * @param stored octets de {@code custom_field_value.value} ({@code set} seulement)
   * @param display valeur affichée ({@code set} seulement)
   * @param activityData octets de {@code activity.data} ({@code set} et {@code clear})
   * @param volatileEntry entrée relative à la date du jour (statut seul)
   */
  public record ValueCase(
      String id,
      String type,
      String body,
      String status,
      @Nullable String stored,
      @Nullable String display,
      @Nullable String activityData,
      boolean volatileEntry) {
    @Override
    public String toString() {
      return id;
    }
  }

  /**
   * Entrée de {@code t3-options.json}.
   *
   * @param id identifiant stable ({@code opt-001}…)
   * @param body corps brut ({@code {"options": …}})
   * @param status statut de Symfony
   * @param stored octets de {@code custom_field.options} ({@code set} seulement)
   */
  public record OptionCase(String id, String body, String status, @Nullable String stored) {
    @Override
    public String toString() {
      return id;
    }
  }

  public static JsonNode values() {
    return read("php-oracle/t3-values.json");
  }

  public static JsonNode options() {
    return read("php-oracle/t3-options.json");
  }

  public static JsonNode corpus() {
    return read("php-oracle/t3-corpus.json");
  }

  public static List<ValueCase> valueCases() {
    List<ValueCase> out = new ArrayList<>();
    for (JsonNode r : values().get("results")) {
      out.add(
          new ValueCase(
              r.get("id").asString(),
              r.get("type").asString(),
              r.get("body").asString(),
              r.get("status").asString(),
              text(r, "stored"),
              text(r, "display"),
              text(r, "activityData"),
              r.path("volatile").asBoolean(false)));
    }
    return out;
  }

  public static List<OptionCase> optionCases() {
    List<OptionCase> out = new ArrayList<>();
    for (JsonNode r : options().get("results")) {
      out.add(
          new OptionCase(
              r.get("id").asString(),
              r.get("body").asString(),
              r.get("status").asString(),
              text(r, "stored")));
    }
    return out;
  }

  /** Nom du champ utilisé par l'oracle ({@code activity.data.field}). */
  public static String fieldName() {
    return values().get("fieldName").asString();
  }

  /**
   * Options du champ {@code select} de l'oracle qui portent un {@code id} (comme {@code
   * array_column($options, 'id')} de PHP).
   */
  public static List<CustomFieldOptions.Option> selectOptions() {
    List<CustomFieldOptions.Option> out = new ArrayList<>();
    for (JsonNode o : values().get("selectOptions")) {
      if (o.has("id")) {
        out.add(
            new CustomFieldOptions.Option(
                o.get("id").asString(), o.get("label").asString(), o.get("color").asString()));
      }
    }
    return out;
  }

  /** SHA-256 hexadécimal d'un fichier. */
  public static String sha256(Path file) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(Files.readAllBytes(file)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static @Nullable String text(JsonNode node, String name) {
    JsonNode v = node.get(name);
    return v == null || v.isNull() ? null : v.asString();
  }

  private static JsonNode read(String resource) {
    try (InputStream in = new ClassPathResource(resource).getInputStream()) {
      return JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException("oracle PHP illisible : " + resource, e);
    }
  }
}

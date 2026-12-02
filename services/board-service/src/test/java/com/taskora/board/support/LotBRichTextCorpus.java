package com.taskora.board.support;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corpus partagé de nettoyage HTML (SC-CARD-041, B-ADR-7 point 5) : {@code
 * src/test/resources/rich-text-corpus/corpus.json}, produit par {@code generate.sh} avec le vrai
 * {@code symfony/html-sanitizer} (rejeu de {@code RichText::clean}). Ne pas modifier le dossier :
 * le lot D lit les mêmes fichiers.
 */
public final class LotBRichTextCorpus {
  private static final String RESOURCE = "/rich-text-corpus/corpus.json";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private LotBRichTextCorpus() {}

  /**
   * Un cas du corpus.
   *
   * @param id identifiant stable ({@code xss-01}…)
   * @param group groupe ({@code xss}, {@code tiptap}, {@code styles}, {@code legacy}, {@code
   *     empty}, {@code links}, {@code big})
   * @param comment commentaire
   * @param input entrée, ou {@code null}
   * @param html vrai si {@code RichText::isHtml} accepte l'entrée rognée
   * @param expected sortie de {@code RichText::clean} de Symfony, ou {@code null}
   */
  public record Case(
      String id,
      String group,
      String comment,
      @Nullable String input,
      boolean html,
      @Nullable String expected) {
    @Override
    public String toString() {
      return id + " (" + comment + ")";
    }

    /** Vrai si la sortie de Symfony n'est pas {@code null}. */
    public boolean hasOutput() {
      return expected != null;
    }
  }

  /** Version de {@code symfony/html-sanitizer} qui a produit les sorties. */
  public static String sanitizerVersion() {
    return root().path("meta").path("symfony/html-sanitizer").asString();
  }

  public static List<Case> all() {
    List<Case> out = new ArrayList<>();
    for (JsonNode c : root().path("cases")) {
      out.add(toCase(c));
    }
    return out;
  }

  public static List<Case> group(String group) {
    return all().stream().filter(c -> c.group().equals(group)).toList();
  }

  public static Case byId(String id) {
    return all().stream()
        .filter(c -> c.id().equals(id))
        .findFirst()
        .orElseThrow(() -> new AssertionError("cas inconnu du corpus : " + id));
  }

  private static JsonNode root() {
    try (InputStream in = LotBRichTextCorpus.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new AssertionError("corpus introuvable : " + RESOURCE);
      }
      return JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Case toCase(JsonNode c) {
    String input;
    if (c.has("inputRepeat")) {
      JsonNode r = c.get("inputRepeat");
      input =
          r.get("prefix").asString()
              + r.get("unit").asString().repeat(r.get("count").asInt())
              + r.get("suffix").asString();
    } else {
      input = c.get("input").isNull() ? null : c.get("input").asString();
    }
    String expected;
    if (c.has("expectedGzipBase64")) {
      expected = gunzip(c.get("expectedGzipBase64").asString());
    } else {
      expected = c.get("expected").isNull() ? null : c.get("expected").asString();
    }
    return new Case(
        c.get("id").asString(),
        c.get("group").asString(),
        c.get("comment").asString(),
        input,
        c.get("html").asBoolean(),
        expected);
  }

  private static String gunzip(String base64) {
    try (GZIPInputStream in =
        new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(base64)))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

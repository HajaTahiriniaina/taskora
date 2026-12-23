package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.InspectStorageUseCase;
import com.taskora.attachment.application.port.in.InspectStorageUseCase.InspectedObject;
import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase;
import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase.ReleaseResult;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/storage/inspect} et {@code /release} (T4), au contrat de Symfony ; toute
 * autre cible de {@code /internal/**} répond 404.
 */
@RestController
public class InternalStorageController {
  private static final int MAX_INSPECT_KEYS = 50;
  private static final int MAX_RELEASE_KEYS = 5000;
  private static final int MAX_KEY_LENGTH = 255;

  /** Garde-fou de mémoire : au-dessus du plus grand corps admis (5 000 clés échappées). */
  private static final int MAX_BODY = 16 * 1024 * 1024;

  private static final Pattern UUID_PATTERN =
      Pattern.compile(
          "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  private final InspectStorageUseCase inspectUseCase;
  private final ReleaseStorageKeysUseCase releaseUseCase;

  /**
   * Crée le contrôleur.
   *
   * @param inspect inspection
   * @param release libération
   */
  public InternalStorageController(
      InspectStorageUseCase inspect, ReleaseStorageKeysUseCase release) {
    this.inspectUseCase = inspect;
    this.releaseUseCase = release;
  }

  /**
   * Inspection.
   *
   * @param request requête
   * @param response réponse
   * @throws IOException lecture ou écriture impossible
   */
  @PostMapping("/internal/storage/inspect")
  public void inspect(HttpServletRequest request, HttpServletResponse response) throws IOException {
    byte[] raw = read(request);
    Map<?, ?> body = raw.length == 0 ? Map.of() : object(raw);
    List<String> keys = keys(required(body, "keys"), MAX_INSPECT_KEYS);
    if (new HashSet<>(keys).size() != keys.size()) {
      throw invalid("keys");
    }
    Map<String, @Nullable Object> objects = new LinkedHashMap<>();
    inspectUseCase
        .inspect(keys)
        .forEach((key, found) ->
            objects.put(key, found.map(InternalStorageController::json).orElse(null)));
    JsonResponses.write(response, 200, JsonResponses.encode(Map.of("objects", objects)));
  }

  /**
   * Libération.
   *
   * @param request requête
   * @param response réponse
   * @throws IOException lecture ou écriture impossible
   */
  @PostMapping("/internal/storage/release")
  public void release(HttpServletRequest request, HttpServletResponse response) throws IOException {
    Map<?, ?> body = object(read(request));
    for (Object field : body.keySet()) {
      if (!"eventId".equals(field) && !"keys".equals(field)) {
        throw new InvalidRequestException("Le champ \"" + field + "\" est inconnu.");
      }
    }
    Object eventId = required(body, "eventId");
    Object rawKeys = required(body, "keys");
    if (!(eventId instanceof String id) || !UUID_PATTERN.matcher(id).matches()) {
      throw invalid("eventId");
    }
    ReleaseResult result =
        releaseUseCase.release(id.toLowerCase(Locale.ROOT), keys(rawKeys, MAX_RELEASE_KEYS));
    Map<String, Object> counts = new LinkedHashMap<>();
    counts.put("released", result.released());
    counts.put("skipped", result.skipped());
    JsonResponses.write(response, 200, JsonResponses.encode(counts));
  }

  /**
   * Autre chemin interne.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @PostMapping("/internal/**")
  public void unknown(HttpServletResponse response) throws IOException {
    WebErrors.json(response, HttpServletResponse.SC_NOT_FOUND, WebErrors.NOT_FOUND);
  }

  private static Map<String, Object> json(InspectedObject object) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("type", object.type());
    out.put("size", object.size());
    return out;
  }

  private static byte[] read(HttpServletRequest request) throws IOException {
    byte[] raw = request.getInputStream().readNBytes(MAX_BODY + 1);
    if (raw.length > MAX_BODY) {
      throw invalidJson();
    }
    return raw;
  }

  /** Objet JSON, décodé strictement comme {@code json_decode}. */
  private static Map<?, ?> object(byte[] raw) {
    try {
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
      if (!text.startsWith("\uFEFF")
          && JSON.readValue(text, Object.class) instanceof Map<?, ?> map
          && wellFormed(map)) {
        return map;
      }
    } catch (CharacterCodingException | JacksonException e) {
      throw invalidJson();
    }
    throw invalidJson();
  }

  /** Aucun substitut isolé : PHP le refuse, et la réponse ne pourrait pas l'encoder. */
  private static boolean wellFormed(@Nullable Object value) {
    return switch (value) {
      case String s ->
          s.codePoints()
              .noneMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
      case List<?> list -> list.stream().allMatch(InternalStorageController::wellFormed);
      case Map<?, ?> map ->
          map.entrySet().stream().allMatch(e -> wellFormed(e.getKey()) && wellFormed(e.getValue()));
      case null, default -> true;
    };
  }

  private static Object required(Map<?, ?> body, String field) {
    Object value = body.get(field);
    if (value == null) {
      throw new InvalidRequestException("Le champ \"" + field + "\" est obligatoire.");
    }
    return value;
  }

  /** Liste de 1 à {@code max} chaînes non vides de 255 points de code au plus. */
  private static List<String> keys(Object value, int max) {
    if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > max) {
      throw invalid("keys");
    }
    List<String> keys = new ArrayList<>(list.size());
    for (Object item : list) {
      if (!(item instanceof String key)
          || key.isEmpty()
          || key.codePointCount(0, key.length()) > MAX_KEY_LENGTH) {
        throw invalid("keys");
      }
      keys.add(key);
    }
    return keys;
  }

  private static InvalidRequestException invalid(String field) {
    return new InvalidRequestException("Le champ \"" + field + "\" est invalide.");
  }

  private static InvalidRequestException invalidJson() {
    return new InvalidRequestException("JSON invalide.");
  }
}

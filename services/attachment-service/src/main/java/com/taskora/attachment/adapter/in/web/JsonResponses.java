package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Réponses JSON de succès de T2, encodées comme {@code JsonResponse} de Symfony (options 15). */
final class JsonResponses {
  private JsonResponses() {}

  /**
   * Encode une table ordonnée dont les valeurs sont nulles, booléennes, entières, textuelles ou des
   * tables du même genre.
   */
  static String encode(Map<String, ?> object) {
    StringBuilder out = new StringBuilder("{");
    String separator = "";
    for (Map.Entry<String, ?> entry : object.entrySet()) {
      out.append(separator);
      separator = ",";
      JsonResponseBody.string(out, entry.getKey());
      out.append(':');
      value(out, entry.getValue());
    }
    return out.append('}').toString();
  }

  private static void value(StringBuilder out, @Nullable Object value) {
    switch (value) {
      case null -> out.append("null");
      case String s -> JsonResponseBody.string(out, s);
      case Boolean b -> out.append(b.booleanValue());
      case Integer i -> out.append(i.intValue());
      case Long l -> out.append(l.longValue());
      case Map<?, ?> map -> out.append(encode(stringKeys(map)));
      default ->
          throw new IllegalArgumentException(
              "Type non encodable en JSON : " + value.getClass().getName());
    }
  }

  private static Map<String, ?> stringKeys(Map<?, ?> map) {
    Map<String, @Nullable Object> copy = new java.util.LinkedHashMap<>();
    map.forEach((k, v) -> copy.put(String.valueOf(k), v));
    return copy;
  }

  static void write(HttpServletResponse response, int status, String json) throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    response.setStatus(status);
    response.setHeader("Cache-Control", "no-cache, private");
    response.setContentType("application/json");
    response.setContentLength(body.length);
    response.getOutputStream().write(body);
    response.flushBuffer();
  }
}

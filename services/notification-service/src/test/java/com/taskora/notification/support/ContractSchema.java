package com.taskora.notification.support;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * Validateur minimal des schémas de {@code notification-service.yaml} (le contrat publié, lu tel
 * quel) : {@code $ref}, {@code type} (dont les listes), {@code required}, {@code properties},
 * {@code additionalProperties: false}, {@code enum}, {@code const}, {@code oneOf}, {@code items},
 * {@code maxItems}, {@code maxLength}, {@code minimum}, {@code maximum}. Rend la liste des écarts.
 */
public final class ContractSchema {
  private static final Path CONTRACT =
      Path.of("..", "..", "docs", "contracts", "openapi", "notification-service.yaml");
  private static final Map<String, Object> SCHEMAS = load();

  private ContractSchema() {}

  @SuppressWarnings("unchecked")
  private static Map<String, Object> load() {
    try (Reader r = Files.newBufferedReader(CONTRACT)) {
      Map<String, Object> doc = (Map<String, Object>) new Yaml().load(r);
      Map<String, Object> components = (Map<String, Object>) doc.get("components");
      return (Map<String, Object>) components.get("schemas");
    } catch (IOException e) {
      throw new IllegalStateException("contrat illisible", e);
    }
  }

  /**
   * Valide une valeur contre un schéma nommé de {@code components.schemas}.
   *
   * @param schema nom du schéma ({@code Notification}, {@code NotificationList}, …)
   * @param value valeur JSON
   * @return écarts, vide si la valeur est conforme
   */
  public static List<String> violations(String schema, JsonNode value) {
    List<String> out = new ArrayList<>();
    check(SCHEMAS.get(schema), value, "$", out);
    return out;
  }

  @SuppressWarnings("unchecked")
  private static void check(Object schemaObject, JsonNode v, String at, List<String> out) {
    Map<String, Object> s = (Map<String, Object>) schemaObject;
    if (s == null) {
      out.add(at + " : schéma inconnu");
      return;
    }
    if (s.get("$ref") instanceof String ref) {
      check(SCHEMAS.get(ref.substring(ref.lastIndexOf('/') + 1)), v, at, out);
      return;
    }
    if (s.get("oneOf") instanceof List<?> options) {
      long matching =
          options.stream()
              .filter(o -> {
                List<String> sub = new ArrayList<>();
                check(o, v, at, sub);
                return sub.isEmpty();
              })
              .count();
      if (matching != 1) {
        out.add(at + " : oneOf satisfait " + matching + " fois");
      }
      return;
    }
    if (s.containsKey("const") && !String.valueOf(s.get("const")).equals(v.asString())) {
      out.add(at + " : const " + s.get("const"));
    }
    if (s.get("enum") instanceof List<?> values && !values.contains(v.asString())) {
      out.add(at + " : hors énumération");
    }
    if (s.containsKey("type") && !typeMatches(s.get("type"), v)) {
      out.add(at + " : type " + s.get("type") + " attendu, reçu " + v.getNodeType());
      return;
    }
    if (v.isString()
        && s.get("maxLength") instanceof Integer max
        && v.asString().codePointCount(0, v.asString().length()) > max) {
      out.add(at + " : plus long que " + max);
    }
    if (v.isIntegralNumber()) {
      if (s.get("minimum") instanceof Number min && v.asLong() < min.longValue()) {
        out.add(at + " : sous " + min);
      }
      if (s.get("maximum") instanceof Number max && v.asLong() > max.longValue()) {
        out.add(at + " : au-dessus de " + max);
      }
    }
    if (v.isObject()) {
      Map<String, Object> properties = (Map<String, Object>) s.get("properties");
      if (s.get("required") instanceof List<?> required) {
        for (Object name : required) {
          if (!v.has(String.valueOf(name))) {
            out.add(at + " : propriété " + name + " absente");
          }
        }
      }
      for (Map.Entry<String, JsonNode> field : v.properties()) {
        if (properties != null && properties.containsKey(field.getKey())) {
          check(properties.get(field.getKey()), field.getValue(), at + "." + field.getKey(), out);
        } else if (Boolean.FALSE.equals(s.get("additionalProperties"))) {
          out.add(at + " : propriété " + field.getKey() + " interdite");
        }
      }
    }
    if (v.isArray()) {
      if (s.get("maxItems") instanceof Integer max && v.size() > max) {
        out.add(at + " : plus de " + max + " éléments");
      }
      for (int i = 0; i < v.size(); i++) {
        check(s.get("items"), v.get(i), at + "[" + i + "]", out);
      }
    }
  }

  private static boolean typeMatches(Object type, JsonNode v) {
    if (type instanceof List<?> types) {
      return types.stream().anyMatch(t -> typeMatches(t, v));
    }
    return switch (String.valueOf(type)) {
      case "object" -> v.isObject();
      case "array" -> v.isArray();
      case "string" -> v.isString();
      case "integer" -> v.isIntegralNumber();
      case "boolean" -> v.isBoolean();
      case "null" -> v.isNull();
      default -> false;
    };
  }
}

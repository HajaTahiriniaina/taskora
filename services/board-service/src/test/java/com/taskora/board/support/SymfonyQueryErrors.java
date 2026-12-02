package com.taskora.board.support;

/**
 * Messages exacts de {@code symfony/http-foundation} 8.1.12 (version de {@code
 * backend/composer.lock}) pour les paramètres de requête mal formés, relevés à l'exécution de
 * {@code Request::create(…)->query} dans un conteneur jetable. Symfony répond toujours 400 : {@code
 * HttpKernel::handleThrowable} (l. 86-87) convertit {@code RequestExceptionInterface} en {@code
 * BadRequestHttpException} (le message est conservé), puis {@code ApiExceptionListener} le rend en
 * {@code {"error": "<message>"}} (statut &lt; 500 : message non masqué).
 *
 * <ul>
 *   <li>{@code InputBag::getInt} (l. 92) et {@code getBoolean} (l. 102) : valeur non convertible ;
 *   <li>{@code InputBag::filter} (l. 152-153) : tableau passé à {@code getInt} ou {@code
 *       getBoolean} ;
 *   <li>{@code InputBag::get} (l. 46) : tableau passé à {@code get} ({@code q}, {@code lists},
 *       {@code members}, {@code labels}, {@code due}, {@code status}) ;
 *   <li>{@code ParameterBag::all} (l. 52) : {@code cf} qui n'est pas un tableau.
 * </ul>
 */
public final class SymfonyQueryErrors {
  private SymfonyQueryErrors() {}

  /**
   * {@code getInt} : texte non entier (vide, {@code abc}, {@code 1.5}, {@code 01}, hors bornes).
   */
  public static String notInt(String name) {
    return "Input value \"" + name + "\" cannot be converted to \"int\".";
  }

  /** {@code getBoolean} : texte non booléen au sens de {@code FILTER_VALIDATE_BOOL}. */
  public static String notBool(String name) {
    return "Input value \"" + name + "\" cannot be converted to \"bool\".";
  }

  /**
   * {@code getInt} ou {@code getBoolean} avec un tableau ({@code offset[]=1}, {@code mine[]=1}).
   */
  public static String arrayGiven(String name) {
    return "Input value \""
        + name
        + "\" contains an array, but \"FILTER_REQUIRE_ARRAY\" or \"FILTER_FORCE_ARRAY\" flags were"
        + " not set.";
  }

  /** {@code get} avec un tableau ({@code q[]=x}, {@code members[]=1}, {@code due[]=day}…). */
  public static String nonScalar(String name) {
    return "Input value \"" + name + "\" contains a non-scalar value.";
  }

  /** {@code all('cf')} avec une chaîne ({@code cf=abc}, {@code cf=}). */
  public static final String CF_NOT_ARRAY =
      "Unexpected value for parameter \"cf\": expecting \"array\", got \"string\".";
}

package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import tools.jackson.databind.JsonNode;

/**
 * Base des tests du lot A : {@link T2ApiTestBase} avec une lecture de corps qui vérifie d'abord que
 * la réponse est un succès (2xx). Un test qui lit le corps d'une réponse manquée (route absente,
 * refus) échoue ainsi avec le statut et le corps reçus, jamais avec une erreur d'accès à un champ
 * absent. Les assertions d'erreur ({@code assertError}) lisent le corps elles-mêmes et ne sont pas
 * concernées.
 */
public abstract class LotATestBase extends T2ApiTestBase {
  /**
   * Corps JSON d'une réponse de succès (masque {@link ApiTestBase#json(Response)}).
   *
   * @param r réponse attendue en 2xx
   * @return le corps lu
   */
  protected static JsonNode json(Response r) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isBetween(200, 299);
    return JSON.readTree(r.asString());
  }
}

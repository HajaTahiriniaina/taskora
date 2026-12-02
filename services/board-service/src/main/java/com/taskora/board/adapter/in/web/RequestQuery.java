package com.taskora.board.adapter.in.web;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Lecture paresseuse des paramètres de requête (B-ADR-14 point 3) : appelée <b>après</b> la
 * politique d'accès, par le {@code Supplier} passé au cas d'utilisation. Une chaîne de requête
 * qu'Apache Tomcat ne sait pas décoder (pourcentage mal formé, UTF-8 invalide) est un paramètre
 * invalide, jamais une erreur serveur.
 */
final class RequestQuery {
  private RequestQuery() {}

  /**
   * Paramètres de la requête.
   *
   * @param request requête servlet
   * @return paramètres, valeurs par nom brut
   * @throws ValidationException {@code Paramètre invalide.} si la chaîne de requête est illisible
   */
  static QueryParams of(HttpServletRequest request) {
    try {
      return QueryParams.ofArrays(request.getParameterMap());
    } catch (RuntimeException e) {
      // Tomcat lève une RuntimeException (InvalidParameterException) sur une requête mal encodée
      throw new ValidationException(DomainMessages.INVALID_PARAMETER);
    }
  }
}

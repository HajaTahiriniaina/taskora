package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardFilter;
import java.util.List;

/**
 * Paramètres déjà analysés du chargement groupé.
 *
 * @param lists identifiants demandés ({@code intval}, zéros retirés), dans l'ordre reçu
 * @param limit taille de la première page de chaque liste, dans [1, 200]
 * @param filter filtres
 */
public record BoardCardsRequest(List<Long> lists, int limit, CardFilter filter) {}

package com.taskora.board.application.port.in;

/**
 * Liste dans la corbeille (schéma {@code TrashedList}).
 *
 * @param list champs de la liste ({@code cardCount} : cartes hors corbeille)
 * @param deletion mise à la corbeille
 */
public record TrashedListView(ListView list, DeletionView deletion) {}

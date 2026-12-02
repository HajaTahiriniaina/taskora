package com.taskora.board.application.port.in;

/**
 * Carte elle-même dans la corbeille (schéma {@code TrashedCard}).
 *
 * @param id carte
 * @param number numéro
 * @param title titre
 * @param listId liste
 * @param listTitle titre de la liste
 * @param listDeleted la liste est elle aussi dans la corbeille
 * @param archived la carte est archivée
 * @param deletion mise à la corbeille
 */
public record TrashedCardView(
    int id,
    int number,
    String title,
    int listId,
    String listTitle,
    boolean listDeleted,
    boolean archived,
    DeletionView deletion) {}

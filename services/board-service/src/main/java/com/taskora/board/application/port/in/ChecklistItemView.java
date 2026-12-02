package com.taskora.board.application.port.in;

/**
 * Élément de checklist exposé (schéma {@code ChecklistItem}).
 *
 * @param id élément
 * @param content texte
 * @param done fait
 * @param position position
 */
public record ChecklistItemView(int id, String content, boolean done, int position) {}

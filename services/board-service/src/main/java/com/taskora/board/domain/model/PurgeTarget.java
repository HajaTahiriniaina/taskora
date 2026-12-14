package com.taskora.board.domain.model;

/** Élément purgeable de la corbeille (B-ADR-17 point 1). */
public enum PurgeTarget {
  /** Carte. */
  CARD,
  /** Liste, avec toutes ses cartes (E30). */
  LIST,
  /** Tableau, avec tout son contenu (E30). */
  BOARD
}

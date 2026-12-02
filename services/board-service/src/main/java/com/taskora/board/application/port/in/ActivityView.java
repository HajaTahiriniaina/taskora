package com.taskora.board.application.port.in;

import java.time.OffsetDateTime;

/**
 * Entrée d'historique ({@code Presenter::activity}).
 *
 * @param id identifiant
 * @param type type ({@code renamed}, {@code moved}… ; relu tel quel)
 * @param dataJson {@code data} telle que stockée (JSON de PHP, relue sans perte)
 * @param actor acteur (utilisateur, externe ou compte supprimé)
 * @param createdAt instant, en heure de Paris
 */
public record ActivityView(
    int id, String type, String dataJson, ActorView actor, OffsetDateTime createdAt) {}

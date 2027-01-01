package com.taskora.board.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Bornes de {@code GET /api/boards/{id}/snapshot} (B-ADR-19), choisies pour le tas de production
 * (614 Mio). Aucune variable d'environnement : les changer demande une nouvelle mesure.
 *
 * @param places copies en mémoire à la fois
 * @param waiting demandes en attente, au plus
 * @param maxWait attente d'une place, au plus
 * @param maxSize données copiées, au plus
 */
@ConfigurationProperties("board.copy")
public record BoardCopyProperties(
    @DefaultValue("2") int places,
    @DefaultValue("20") int waiting,
    @DefaultValue("10s") Duration maxWait,
    @DefaultValue("32MB") DataSize maxSize) {}

package com.taskora.attachment.domain.model;

/**
 * Mode de diffusion d'une clé ({@code Uploads::delivery}).
 *
 * @param inline affiché ou joué dans le navigateur
 * @param type type forcé
 */
public record DeliveryRule(boolean inline, String type) {}

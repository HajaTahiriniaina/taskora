package com.taskora.board.config;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Destinataire des appels de stockage et de miniature (T4, SC-ATTACH-067) : {@code
 * board.storage.internal-url} ← {@code STORAGE_INTERNAL_URL} et {@code board.storage.secret} ←
 * {@code INTERNAL_SECRET_BOARD_TO_ATTACHMENT}. Squelette sans comportement : enregistrement, choix
 * de l'adresse et garde sont à écrire (BackCodeur, lot D).
 *
 * @param internalUrl adresse fixe ({@code http://web:8088}), vide par défaut
 * @param secret secret envoyé à cette adresse, vide par défaut ; jamais dans {@link #toString()}
 */
@ConfigurationProperties("board.storage")
public record StorageEndpointProperties(@Nullable String internalUrl, @Nullable String secret) {

  @Override
  public String toString() {
    return "StorageEndpointProperties[secret masqué]";
  }
}

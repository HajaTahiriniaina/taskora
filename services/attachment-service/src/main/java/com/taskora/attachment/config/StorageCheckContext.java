package com.taskora.attachment.config;

import org.springframework.context.annotation.Import;

/**
 * Contexte minimal de {@code --attachment.storage-check} et {@code --attachment.storage-list} :
 * configuration validée et stockage seulement, sans autoconfiguration (ni serveur web, ni {@code
 * DataSource}, ni Flyway). Exclu du balayage du contexte complet.
 */
@Import({PropertiesConfig.class, StorageConfig.class})
class StorageCheckContext {}

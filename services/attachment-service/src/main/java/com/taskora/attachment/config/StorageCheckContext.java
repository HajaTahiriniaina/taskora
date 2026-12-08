package com.taskora.attachment.config;

import org.springframework.context.annotation.Import;

/**
 * Contexte minimal de {@code --attachment.storage-check} : configuration validée et stockage
 * seulement, sans autoconfiguration (ni serveur web, ni {@code DataSource}, ni Flyway). Sans
 * {@code @Configuration} : jamais retenu par le balayage du contexte complet.
 */
@Import({PropertiesConfig.class, StorageConfig.class})
class StorageCheckContext {}

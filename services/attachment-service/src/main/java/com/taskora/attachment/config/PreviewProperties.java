package com.taskora.attachment.config;

import java.time.Duration;

/**
 * Propriétés internes {@code attachment.preview.*} (A-ATT-24 point 2). Squelette de T3 : ni
 * liaison, ni valeurs par défaut, ni bean.
 *
 * @param connectTimeout {@code connect-timeout}, 5 s par défaut
 * @param timeout {@code timeout}, 240 s par défaut
 * @param maxPdfBytes {@code max-pdf-bytes}, 104857600 par défaut
 * @param concurrency {@code concurrency}, 2 par défaut
 * @param slotWait {@code wait} (un composant de record ne peut pas s'appeler {@code wait}), 120 s
 *     par défaut
 */
public record PreviewProperties(
    Duration connectTimeout,
    Duration timeout,
    long maxPdfBytes,
    int concurrency,
    Duration slotWait) {}

package com.taskora.notification.application.port.in;

import java.util.List;

/**
 * Corps de {@code GET /api/push}.
 *
 * @param configured les deux clés VAPID sont configurées
 * @param publicKey chaîne publique configurée, inchangée, ou vide
 * @param devices appareils du compte, du plus récent au plus ancien
 */
public record PushConfigView(boolean configured, String publicKey, List<DeviceView> devices) {}

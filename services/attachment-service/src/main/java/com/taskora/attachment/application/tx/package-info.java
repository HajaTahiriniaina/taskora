/**
 * Code transactionnel d'attachment-service (A-ATT-1 point 4) : seul paquet autorisé à appeler
 * {@code UnitOfWorkPort.inTransaction}. Il ne dépend d'aucun port ni adaptateur réseau (stockage,
 * détection, Gotenberg, clients HTTP, AWS SDK). Vide en T0.
 */
package com.taskora.attachment.application.tx;

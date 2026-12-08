<?php

namespace App\Controller;

use Symfony\Component\HttpFoundation\JsonResponse;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpKernel\Attribute\AsController;
use Symfony\Component\Routing\Attribute\Route;

/**
 * Inspection des objets du stockage, appelée par board-service avant la transaction d'un commentaire
 * (T4, B-ADR-6, B-ADR-16, U10), contrat docs/contracts/openapi/symfony.internal.yaml
 * (inspectStorageObjects) : secret INTERNAL_SECRET_BOARD_TO_SYMFONY seul (InternalCaller::requireBoard),
 * contrôlé avant le corps ; lecture seule par FileStorage::info, sans effet ; une entrée par clé demandée,
 * `objects` toujours un objet JSON ; toute erreur du stockage autre qu'« objet absent » → 500.
 *
 * Squelette (BackTesteur, SC-COMMENT-023) : implémentation par BackCodeur.
 */
#[AsController]
class InternalStorageController
{
    #[Route('/internal/storage/inspect', methods: ['POST'])]
    public function inspect(Request $request): JsonResponse
    {
        throw new \LogicException('BackCodeur');
    }
}

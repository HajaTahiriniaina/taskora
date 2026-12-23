<?php

namespace App\Controller;

use App\Entity\Attachment;
use App\Service\InternalCaller;
use App\Service\Uploads;
use Doctrine\ORM\EntityManagerInterface;
use Symfony\Component\HttpFoundation\JsonResponse;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpKernel\Attribute\AsController;
use Symfony\Component\HttpKernel\Exception\NotFoundHttpException;
use Symfony\Component\Routing\Attribute\Route;

/**
 * Miniature d'une pièce jointe, appelée par board-service (U12, B-ADR-5), contrat
 * docs/contracts/openapi/symfony.internal.yaml (ensureThumbnail). Secret
 * INTERNAL_SECRET_BOARD_TO_SYMFONY, ou INTERNAL_SECRET_BOARD_TO_ATTACHMENT pendant la transition T4,
 * contrôlé avant la recherche. Reprend Uploads::thumbnailFor
 * (miniature existante réutilisée ; non image ou échec du stockage → thumbKey null, sans trace).
 */
#[AsController]
class InternalThumbnailController
{
    public function __construct(
        private EntityManagerInterface $em,
        private Uploads $uploads,
        private InternalCaller $caller,
    ) {}

    #[Route('/internal/attachments/{id}/thumbnail', requirements: ['id' => '\d+'], methods: ['POST'])]
    public function ensure(Request $request, int $id): JsonResponse
    {
        $this->caller->requireStorageCaller($request);
        $attachment = $this->em->find(Attachment::class, $id) ?? throw new NotFoundHttpException('Ressource introuvable.');
        $key = $this->uploads->thumbnailFor($attachment);
        if (null !== $key) {
            $this->em->flush();
        }

        return new JsonResponse(['thumbKey' => $key]);
    }
}

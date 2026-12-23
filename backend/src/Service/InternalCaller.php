<?php

namespace App\Service;

use Psr\Log\LoggerInterface;
use Symfony\Component\DependencyInjection\Attribute\Autowire;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpKernel\Exception\UnauthorizedHttpException;

/**
 * Un secret par appelant pour les endpoints /internal/** (U12, B-ADR-5 §6), en-tête
 * X-Internal-Secret comparé par hash_equals :
 * - identity-service (claim seulement) : INTERNAL_SECRET_IDENTITY_TO_BOARD, secret d'identity partagé
 *   avec board-service pour l'adresse fixe du claim (U14, phase-3-board-workorder-t0-t1.md §14), et
 *   INTERNAL_API_SECRET, secret historique d'identity gardé pendant la transition. Les deux
 *   appartiennent à identity : U12 est respecté ;
 * - board-service (/internal/notifications…) : INTERNAL_SECRET_BOARD_TO_SYMFONY seul ; sur
 *   /internal/notifications seulement, INTERNAL_SECRET_BOARD_TO_NOTIFICATION est accepté en plus
 *   pendant la transition vers notification-service (T3, D-NOTIF-4 = a) ; vide → ignoré, égal à un
 *   secret d'identity → refusé seul ;
 * - board-service (inspection, libération et miniature) : INTERNAL_SECRET_BOARD_TO_ATTACHMENT est
 *   accepté en plus, sur ces trois endpoints seulement, pendant la transition vers
 *   attachment-service (T4, SC-ATTACH-068) ; vide → ignoré, égal à un secret d'identity ou de
 *   notification → refusé seul.
 * Secret attendu vide, ou collision entre secrets non vides (identity = board, ou les deux secrets
 * d'identity égaux) → toujours 401, journal ERROR sans valeur.
 */
class InternalCaller
{
    public const DENIED = 'Accès interne refusé.';

    public function __construct(
        private LoggerInterface $logger,
        #[Autowire('%env(default::INTERNAL_API_SECRET)%')]
        private ?string $identitySecret = null,
        #[Autowire('%env(default::INTERNAL_SECRET_BOARD_TO_SYMFONY)%')]
        private ?string $boardSecret = null,
        #[Autowire('%env(default::INTERNAL_SECRET_IDENTITY_TO_BOARD)%')]
        private ?string $identityClaimSecret = null,
        #[Autowire('%env(default::INTERNAL_SECRET_BOARD_TO_NOTIFICATION)%')]
        private ?string $notificationSecret = null,
        #[Autowire('%env(default::INTERNAL_SECRET_BOARD_TO_ATTACHMENT)%')]
        private ?string $attachmentSecret = null,
    ) {}

    /**
     * Appelant identity-service (POST /internal/invitations/claim) : accepte
     * INTERNAL_SECRET_IDENTITY_TO_BOARD ou INTERNAL_API_SECRET (U14, §14.4).
     */
    public function requireIdentity(Request $request): void
    {
        $candidates = array_values(array_filter(
            [(string) $this->identityClaimSecret, (string) $this->identitySecret],
            static fn (string $secret): bool => '' !== $secret,
        ));
        if ([] === $candidates) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_IDENTITY_TO_BOARD et INTERNAL_API_SECRET sont vides ou absents.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        $board = (string) $this->boardSecret;
        foreach ($candidates as $candidate) {
            if ($candidate === $board) {
                $this->logger->error('Appel interne refusé : un secret d\'identity (INTERNAL_SECRET_IDENTITY_TO_BOARD ou INTERNAL_API_SECRET) est égal à INTERNAL_SECRET_BOARD_TO_SYMFONY.');
                throw new UnauthorizedHttpException('Internal', self::DENIED);
            }
        }
        if (2 === count($candidates) && $candidates[0] === $candidates[1]) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_IDENTITY_TO_BOARD et INTERNAL_API_SECRET sont égaux.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }

        $given = $request->headers->get('X-Internal-Secret');
        if (!is_string($given)) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        // Comparaison contre chaque candidat, sans sortie anticipée.
        $accepted = false;
        foreach ($candidates as $candidate) {
            $accepted = hash_equals($candidate, $given) || $accepted;
        }
        if (!$accepted) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
    }

    /** Appelant board-service : INTERNAL_SECRET_BOARD_TO_SYMFONY seul. */
    public function requireBoard(Request $request): void
    {
        $expected = (string) $this->boardSecret;
        if ('' === $expected) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_BOARD_TO_SYMFONY est vide ou absent.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        $this->refuseIdentityCollision($expected);
        $given = $request->headers->get('X-Internal-Secret');
        if (!is_string($given) || !hash_equals($expected, $given)) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
    }

    /**
     * Appelant board-service sur POST /internal/notifications (SC-NOTIF-038) : ancien ou nouveau
     * secret. Sans INTERNAL_SECRET_BOARD_TO_NOTIFICATION, identique à requireBoard.
     */
    public function requireNotificationCaller(Request $request): void
    {
        $this->requireBoardInTransition($request, (string) $this->notificationSecret, 'INTERNAL_SECRET_BOARD_TO_NOTIFICATION');
    }

    /**
     * Appelant board-service sur l'inspection, la libération et la miniature (SC-ATTACH-068) :
     * ancien ou nouveau secret. Sans INTERNAL_SECRET_BOARD_TO_ATTACHMENT, identique à requireBoard.
     */
    public function requireStorageCaller(Request $request): void
    {
        $new = (string) $this->attachmentSecret;
        $this->requireBoardInTransition($request, $new, 'INTERNAL_SECRET_BOARD_TO_ATTACHMENT', [
            'INTERNAL_SECRET_BOARD_TO_NOTIFICATION' => (string) $this->notificationSecret,
        ]);
    }

    /**
     * @param array<string, string> $otherSecrets secrets, hors identity, auxquels le nouveau ne doit
     *                                            pas être égal, indexés par nom de variable
     */
    private function requireBoardInTransition(Request $request, string $new, string $newName, array $otherSecrets = []): void
    {
        if ('' === $new) {
            $this->requireBoard($request);

            return;
        }
        $old = (string) $this->boardSecret;
        if ('' !== $old) {
            $this->refuseIdentityCollision($old);
        }
        if ($new === $old) {
            $this->logger->error(sprintf('Appel interne refusé : %s et INTERNAL_SECRET_BOARD_TO_SYMFONY sont égaux.', $newName));
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        $candidates = '' === $old ? [] : [$old];
        $collision = array_search($new, $otherSecrets, true);
        if ($new === (string) $this->identitySecret || $new === (string) $this->identityClaimSecret) {
            $this->logger->error(sprintf('Secret interne ignoré : %s est égal à un secret d\'identity (INTERNAL_SECRET_IDENTITY_TO_BOARD ou INTERNAL_API_SECRET).', $newName));
        } elseif (false !== $collision) {
            $this->logger->error(sprintf('Secret interne ignoré : %s est égal à %s.', $newName, $collision));
        } else {
            $candidates[] = $new;
        }

        $given = $request->headers->get('X-Internal-Secret');
        if (!is_string($given)) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        // Comparaison contre chaque candidat, sans sortie anticipée.
        $accepted = false;
        foreach ($candidates as $candidate) {
            $accepted = hash_equals($candidate, $given) || $accepted;
        }
        if (!$accepted) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
    }

    private function refuseIdentityCollision(string $expected): void
    {
        if ($expected === (string) $this->identitySecret) {
            $this->logger->error('Appel interne refusé : INTERNAL_API_SECRET et INTERNAL_SECRET_BOARD_TO_SYMFONY sont égaux.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        if ($expected === (string) $this->identityClaimSecret) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_IDENTITY_TO_BOARD et INTERNAL_SECRET_BOARD_TO_SYMFONY sont égaux.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
    }
}

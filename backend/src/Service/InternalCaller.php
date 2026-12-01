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
 * - board-service (/internal/notifications…) : INTERNAL_SECRET_BOARD_TO_SYMFONY seul.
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

    /** Appelant board-service (POST /internal/notifications et suivants). */
    public function requireBoard(Request $request): void
    {
        $expected = (string) $this->boardSecret;
        if ('' === $expected) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_BOARD_TO_SYMFONY est vide ou absent.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        if ($expected === (string) $this->identitySecret) {
            $this->logger->error('Appel interne refusé : INTERNAL_API_SECRET et INTERNAL_SECRET_BOARD_TO_SYMFONY sont égaux.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        if ($expected === (string) $this->identityClaimSecret) {
            $this->logger->error('Appel interne refusé : INTERNAL_SECRET_IDENTITY_TO_BOARD et INTERNAL_SECRET_BOARD_TO_SYMFONY sont égaux.');
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
        $given = $request->headers->get('X-Internal-Secret');
        if (!is_string($given) || !hash_equals($expected, $given)) {
            throw new UnauthorizedHttpException('Internal', self::DENIED);
        }
    }
}

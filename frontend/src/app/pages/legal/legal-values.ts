import { DOCUMENT } from '@angular/common';
import { computed, inject, Signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';

import { LegalField, LegalInfoService } from '../../core/legal-info.service';

/**
 * Textes à afficher pour les champs de legal.json, sur une page légale (à appeler à l'injection).
 * Remonte aussi en haut de page : on arrive souvent ici par un lien placé en bas d'un écran.
 */
export function legalValues(): Signal<Record<LegalField, string>> {
  inject(DOCUMENT).documentElement.scrollTop = 0;
  const info = toSignal(inject(LegalInfoService).load());
  return computed(() => {
    const loaded = info();
    const text = (key: LegalField, missing = 'À compléter') =>
      loaded ? (loaded[key] ?? missing) : 'Chargement…';
    return {
      backupRetention: text('backupRetention'),
      contactEmail: text('contactEmail'),
      dataCountry: text('dataCountry'),
      editorAddress: text(
        'editorAddress',
        loaded?.nonProfessionalEditor ? 'Non publiée (éditeur non professionnel)' : undefined,
      ),
      editorName: text('editorName'),
      hostAddress: text('hostAddress'),
      hostContact: text('hostContact'),
      hostName: text('hostName'),
      legalBasis: text('legalBasis'),
      logRetention: text('logRetention'),
      publicationDirector: text('publicationDirector'),
      requestDelay: text('requestDelay'),
      supervisoryAuthority: text('supervisoryAuthority'),
    };
  });
}

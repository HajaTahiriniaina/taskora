import { HttpBackend, HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, map, Observable, of } from 'rxjs';

/** Champs de texte de legal.json. */
export type LegalField = Exclude<keyof LegalInfo, 'nonProfessionalEditor'>;

export interface LegalInfo {
  backupRetention: null | string;
  contactEmail: null | string;
  dataCountry: null | string;
  editorAddress: null | string;
  editorName: null | string;
  hostAddress: null | string;
  hostContact: null | string;
  hostName: null | string;
  legalBasis: null | string;
  logRetention: null | string;
  /** Présent seulement à `true` : l'éditeur peut alors ne pas publier son adresse. */
  nonProfessionalEditor?: true;
  publicationDirector: null | string;
  requestDelay: null | string;
  supervisoryAuthority: null | string;
}

/** Valeur d'un champ : texte sans espaces de bord, ou null s'il est absent, vide ou pas un texte. */
function field(source: Record<string, unknown>, key: LegalField): null | string {
  const value = source[key];
  return typeof value === 'string' ? value.trim() || null : null;
}

function parse(body: string): LegalInfo {
  let json: unknown;
  try {
    json = JSON.parse(body);
  } catch {
    json = null;
  }
  // Seul un objet porte ces clés : sur un tableau, un nombre ou une chaîne, elles sont absentes.
  const source = (json ?? {}) as Record<string, unknown>;
  return {
    backupRetention: field(source, 'backupRetention'),
    contactEmail: field(source, 'contactEmail'),
    dataCountry: field(source, 'dataCountry'),
    editorAddress: field(source, 'editorAddress'),
    editorName: field(source, 'editorName'),
    hostAddress: field(source, 'hostAddress'),
    hostContact: field(source, 'hostContact'),
    hostName: field(source, 'hostName'),
    legalBasis: field(source, 'legalBasis'),
    logRetention: field(source, 'logRetention'),
    publicationDirector: field(source, 'publicationDirector'),
    requestDelay: field(source, 'requestDelay'),
    supervisoryAuthority: field(source, 'supervisoryAuthority'),
    ...(source['nonProfessionalEditor'] === true && { nonProfessionalEditor: true }),
  };
}

/** Lit /legal.json, fichier statique du serveur (SC-PROD-602). N'émet jamais d'erreur. */
@Injectable({ providedIn: 'root' })
export class LegalInfoService {
  // Sans intercepteur : ni en-tête Authorization, ni toast, ni déconnexion sur un 401.
  private http = new HttpClient(inject(HttpBackend));

  load(): Observable<LegalInfo> {
    return this.http.get('/legal.json', { responseType: 'text' }).pipe(
      catchError(() => of('')),
      map(parse),
    );
  }
}

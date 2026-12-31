import { Injectable } from '@angular/core';
import { NEVER, Observable } from 'rxjs';

export interface LegalInfo {
  contactEmail: null | string;
  editorAddress: null | string;
  editorName: null | string;
  hostAddress: null | string;
  hostContact: null | string;
  hostName: null | string;
  publicationDirector: null | string;
}

/** Squelette (lot 6) : interface figée, aucun comportement. */
@Injectable({ providedIn: 'root' })
export class LegalInfoService {
  load(): Observable<LegalInfo> {
    return NEVER;
  }
}

import { InjectionToken } from '@angular/core';

/** Textes d'une version d'essai sans stockage protégé. */
export interface PlatformTrial {
  /** Bandeau affiché en permanence. */
  notice: string;
  /** Où se trouve le jeton, sur « Mon compte ». */
  token: string;
}

/** `null` : application normale, sur téléphone. */
export const PLATFORM_TRIAL = new InjectionToken<null | PlatformTrial>('PLATFORM_TRIAL', {
  factory: () => null,
  providedIn: 'root',
});

import { inject, Injectable, InjectionToken } from '@angular/core';

/** Adresse de l'API, sans barre finale. Web : même origine. Le mobile fournit celle de son serveur. */
export const API_BASE_URL = new InjectionToken<string>('API_BASE_URL', {
  factory: () => '/api',
  providedIn: 'root',
});

export interface PublicOrigins {
  /** Placée devant `/uploads/…` ; vide : adresse relative, en même origine. */
  files: string;
  /** Placée devant les liens donnés à d'autres personnes. */
  links: string;
}

/** Par défaut (web) : fichiers relatifs, liens sur l'adresse de la page. */
export const PUBLIC_ORIGINS = new InjectionToken<PublicOrigins>('PUBLIC_ORIGINS', {
  factory: () => ({ files: '', links: location.origin }),
  providedIn: 'root',
});

/** Adresses utilisables hors de l'application : fichiers rendus par l'API et liens à copier. */
@Injectable({ providedIn: 'root' })
export class PublicUrls {
  private readonly origins = inject(PUBLIC_ORIGINS);

  /** Un fichier de Taskora (`/uploads/…`) ; toute autre adresse est rendue telle quelle. */
  file(url: string): string {
    return url.startsWith('/uploads/') ? this.origins.files + url : url;
  }

  /** Lien complet vers une page de l'application web (`/boards/3?card=5`). */
  link(path: string): string {
    return this.origins.links + path;
  }
}

import { inject, Injectable } from '@angular/core';
import { AppLauncher } from '@capacitor/app-launcher';
import { PublicUrls } from '@taskora/core/server-address';

/** Liens ouverts hors de l'application, qui n'affiche jamais une page d'ailleurs. */
export abstract class ExternalLinks {
  /** Toute autre adresse que http, https ou mailto est ignorée. */
  async open(address: string): Promise<void> {
    if (isSafe(address)) {
      await this.launch(address);
    }
  }

  protected abstract launch(address: string): Promise<void>;
}

@Injectable({ providedIn: 'root' })
export class CapacitorExternalLinks extends ExternalLinks {
  protected async launch(url: string): Promise<void> {
    await AppLauncher.openUrl({ url });
  }
}

/** Adresse complète d'un lien rendu par le serveur, ou `null` s'il ne doit pas être ouvert. */
@Injectable({ providedIn: 'root' })
export class LinkAddresses {
  private readonly publicUrls = inject(PublicUrls);

  resolve(address: null | string): null | string {
    if (!address) {
      return null;
    }
    const complete = address.startsWith('/uploads/')
      ? this.publicUrls.file(address)
      : /^\/(?![/\\])/.test(address)
        ? this.publicUrls.link(address)
        : address;
    return isSafe(complete) ? complete : null;
  }
}

function isSafe(address: string): boolean {
  return (
    URL.canParse(address) && ['http:', 'https:', 'mailto:'].includes(new URL(address).protocol)
  );
}

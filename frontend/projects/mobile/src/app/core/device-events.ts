import { Signal } from '@angular/core';

/** Ce que le système dit à l'application : premier plan et réseau. */
export abstract class DeviceEvents {
  abstract readonly foreground: Signal<boolean>;
  /** Un réseau est branché ; ne dit pas que le serveur répond. */
  abstract readonly online: Signal<boolean>;
  /** Met l'application à l'arrière-plan (bouton retour d'Android sur le premier écran). */
  abstract minimize(): Promise<void>;
}

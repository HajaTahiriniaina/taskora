import { Injectable, signal } from '@angular/core';
import { App } from '@capacitor/app';
import { Network } from '@capacitor/network';

import { DeviceEvents } from './device-events';

@Injectable({ providedIn: 'root' })
export class CapacitorDeviceEvents extends DeviceEvents {
  readonly foreground = signal(true);
  readonly online = signal(true);

  constructor() {
    super();
    void App.addListener('appStateChange', ({ isActive }) => this.foreground.set(isActive));
    void Network.addListener('networkStatusChange', ({ connected }) => this.online.set(connected));
    // État inconnu : on essaie, le serveur répondra ou non.
    void Network.getStatus().then(
      ({ connected }) => this.online.set(connected),
      () => undefined,
    );
  }

  minimize(): Promise<void> {
    return App.minimizeApp();
  }
}

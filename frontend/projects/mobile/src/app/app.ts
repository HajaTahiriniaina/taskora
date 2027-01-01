import { Component, DestroyRef, inject, viewChild } from '@angular/core';
import { IonApp, IonRouterOutlet, Platform } from '@ionic/angular';

import { AutoSyncService } from './core/auto-sync.service';
import { DeviceEvents } from './core/device-events';
import { PLATFORM_TRIAL } from './platform/platform-trial';

/** Sous la priorité d'Ionic (0), qui revient d'abord à la page précédente. */
const LAST_RESORT = -1;

@Component({
  imports: [IonApp, IonRouterOutlet],
  selector: 'tk-root',
  template: `<ion-app>
    @if (trial) {
      <p class="tk-trial" data-testid="platform-notice" role="note">{{ trial.notice }}</p>
    }
    <ion-router-outlet />
  </ion-app>`,
})
export class App {
  protected readonly trial = inject(PLATFORM_TRIAL);
  private readonly outlet = viewChild.required(IonRouterOutlet);

  constructor() {
    const device = inject(DeviceEvents);
    inject(AutoSyncService).start();
    const back = inject(Platform).backButton.subscribeWithPriority(LAST_RESORT, () => {
      if (!this.outlet().canGoBack()) {
        void device.minimize();
      }
    });
    inject(DestroyRef).onDestroy(() => back.unsubscribe());
  }
}

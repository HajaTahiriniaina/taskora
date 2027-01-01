import { Component, inject } from '@angular/core';
import { IonApp, IonRouterOutlet } from '@ionic/angular';

import { PLATFORM_TRIAL } from './platform/platform-trial';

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
}

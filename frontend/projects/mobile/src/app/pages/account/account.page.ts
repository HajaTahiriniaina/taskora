import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import {
  AlertController,
  IonButton,
  IonContent,
  IonHeader,
  IonTitle,
  IonToolbar,
  NavController,
} from '@ionic/angular';

import { SERVER_URL } from '../../core/server-url';
import { SessionCheck, SessionService } from '../../core/session.service';
import { PLATFORM_TRIAL } from '../../platform/platform-trial';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IonButton, IonContent, IonHeader, IonTitle, IonToolbar],
  selector: 'tk-account',
  templateUrl: './account.page.html',
})
export class AccountPage {
  protected readonly check = signal<null | SessionCheck>(null);
  protected readonly server = inject(SERVER_URL);
  protected readonly session = inject(SessionService);
  protected readonly tokenStored = signal<boolean | null>(null);
  protected readonly trial = inject(PLATFORM_TRIAL);
  private readonly alerts = inject(AlertController);
  private readonly navigation = inject(NavController);

  ionViewWillEnter(): void {
    void this.refresh();
  }

  protected async logout(): Promise<void> {
    const alert = await this.alerts.create({
      buttons: [
        { role: 'cancel', text: 'Annuler' },
        { role: 'destructive', text: 'Se déconnecter' },
      ],
      header: 'Se déconnecter ?',
      message: 'Le jeton et les données enregistrées sur ce téléphone seront effacés.',
    });
    await alert.present();
    const { role } = await alert.onDidDismiss();
    if (role !== 'destructive') {
      return;
    }
    // Un effacement incomplet est signalé sur la page de connexion (`erasureFailed`).
    await this.session.logout().catch(() => undefined);
    await this.navigation.navigateRoot('/connexion', { replaceUrl: true });
  }

  protected openControl(): void {
    void this.navigation.navigateForward('/controle');
  }

  private async refresh(): Promise<void> {
    this.check.set(null);
    this.tokenStored.set(await this.session.hasStoredToken().catch(() => null));
    const check = await this.session.verify();
    this.check.set(check);
    if (check === 'expired') {
      await this.navigation.navigateRoot('/connexion', { replaceUrl: true });
    }
  }
}

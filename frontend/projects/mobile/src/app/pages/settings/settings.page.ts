import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { AlertController, IonContent, IonHeader, NavController } from '@ionic/angular';
import { AvatarComponent } from '@taskora/core/avatar.component';
import { IconComponent } from '@taskora/core/icon.component';

import { AutoSyncService } from '../../core/auto-sync.service';
import { MAX_TOTAL } from '../../core/file-store';
import { FilesService } from '../../core/files.service';
import { formatSize, formatSyncTime } from '../../core/format';
import { LocalStore, StoredFile } from '../../core/local-store';
import { SERVER_URL } from '../../core/server-url';
import { SessionCheck, SessionService } from '../../core/session.service';
import { SyncService } from '../../core/sync.service';
import { PLATFORM_TRIAL } from '../../platform/platform-trial';
import { HeaderComponent } from '../../ui/header.component';
import { EncryptionProofComponent } from './encryption-proof.component';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AvatarComponent,
    EncryptionProofComponent,
    HeaderComponent,
    IconComponent,
    IonContent,
    IonHeader,
  ],
  selector: 'tk-settings',
  styleUrl: './settings.page.scss',
  templateUrl: './settings.page.html',
})
export class SettingsPage {
  protected readonly check = signal<null | SessionCheck>(null);
  protected readonly fileError = signal<null | string>(null);
  protected readonly files = inject(FilesService);
  protected readonly formatSize = formatSize;
  protected readonly keptFiles = computed(() =>
    [...this.files.keptFiles()]
      .sort((a, b) => a.name.localeCompare(b.name, 'fr'))
      .map((file) => ({ file, id: file.path.split('/')[1] })),
  );
  protected readonly server = inject(SERVER_URL);
  protected readonly session = inject(SessionService);
  protected readonly space = computed(() =>
    this.files.available
      ? `${formatSize(this.files.usedBytes())} sur ${MAX_TOTAL / 1024 / 1024} Mo`
      : 'Fichiers hors ligne non disponibles ici',
  );
  protected readonly syncTime = signal('…');
  protected readonly tokenStored = signal<boolean | null>(null);
  protected readonly trial = inject(PLATFORM_TRIAL);
  private readonly alerts = inject(AlertController);
  private readonly auto = inject(AutoSyncService);
  private readonly navigation = inject(NavController);
  private readonly store = inject(LocalStore);
  private readonly sync = inject(SyncService);

  constructor() {
    effect(() => {
      this.sync.revision();
      if (this.session.account()) {
        untracked(() => void this.readSyncTime());
      }
    });
  }

  ionViewWillEnter(): void {
    this.auto.openBoard.set(null);
    if (this.session.account()) {
      void this.verify();
    }
  }

  protected back(): void {
    void this.navigation.navigateBack(this.session.account() ? '/tableaux' : '/connexion');
  }

  protected async logout(): Promise<void> {
    const alert = await this.alerts.create({
      buttons: [
        { role: 'cancel', text: 'Annuler' },
        { role: 'destructive', text: 'Se déconnecter' },
      ],
      header: 'Se déconnecter ?',
      message:
        'Vos tableaux, les fichiers gardés hors ligne et la session seront effacés de ce téléphone. Rien n’est effacé sur le serveur.',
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

  protected async open(file: StoredFile): Promise<void> {
    await this.onFile(() => this.files.open(file), `« ${file.name} » n’a pas pu être ouvert.`);
  }

  protected reconnect(): void {
    void this.navigation.navigateForward('/connexion');
  }

  protected async release(file: StoredFile): Promise<void> {
    await this.onFile(() => this.files.release(file), `« ${file.name} » n’a pas pu être retiré.`);
  }

  private async onFile(action: () => Promise<void>, failure: string): Promise<void> {
    this.fileError.set(null);
    await action().catch(() => this.fileError.set(failure));
  }

  private async readSyncTime(): Promise<void> {
    try {
      const times = (await this.store.boards()).map((row) => row.syncedAt ?? 0);
      const last = Math.max(0, ...times);
      this.syncTime.set(last ? formatSyncTime(last) : 'jamais');
    } catch (error) {
      this.sync.report(error);
      this.syncTime.set('inconnue : données illisibles');
    }
  }

  private async verify(): Promise<void> {
    this.check.set(null);
    this.tokenStored.set(await this.session.hasStoredToken().catch(() => null));
    this.check.set(await this.session.verify());
  }
}

import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import {
  IonButton,
  IonContent,
  IonHeader,
  IonTitle,
  IonToolbar,
  NavController,
} from '@ionic/angular';

import { EncryptionProof, LocalStore } from '../../core/local-store';
import { ServerHealth, ServerHealthService } from '../../core/server-health.service';
import { SessionService } from '../../core/session.service';

const MARKER = 'controle.marqueur';
const DATABASE_ERROR = 'La base locale est indisponible.';
const HEALTH_LABELS: Record<ServerHealth, string> = {
  'not-configured': 'non configuré',
  ok: 'joignable',
  unavailable: 'indisponible',
  unreachable: 'injoignable',
};

/** Preuve technique du lot 0 (base chiffrée en build release). Disparaît au lot 4. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IonButton, IonContent, IonHeader, IonTitle, IonToolbar],
  selector: 'tk-control',
  templateUrl: './control.page.html',
})
export class ControlPage {
  protected readonly busy = signal(false);
  protected readonly error = signal<null | string>(null);
  protected readonly proof = signal<EncryptionProof | null>({
    headerIsPlain: null,
    opensOnlyWithKey: null,
  });
  protected readonly server = signal('vérification…');
  protected readonly value = signal('Lecture en cours…');
  private readonly health = inject(ServerHealthService);
  private readonly local = inject(LocalStore);
  private readonly navigation = inject(NavController);
  private readonly session = inject(SessionService);

  ionViewWillEnter(): void {
    void this.health.check().then((state) => this.server.set(HEALTH_LABELS[state]));
    void this.withDatabase(() => this.show());
  }

  protected back(): void {
    void this.navigation.navigateBack(this.session.user() ? '/compte' : '/connexion');
  }

  /** Ni « non prouvé » ni l'absence de chiffrement (`undefined`) ne sont présentés comme « oui ». */
  protected label(isProtected: boolean | null | undefined): string {
    if (isProtected === undefined) {
      return 'non vérifiable ici';
    }
    if (isProtected === null) {
      return 'non prouvé';
    }
    return isProtected ? 'oui' : 'non';
  }

  protected notPlain(): boolean | null | undefined {
    const headerIsPlain = this.proof()?.headerIsPlain;
    return typeof headerIsPlain === 'boolean' ? !headerIsPlain : headerIsPlain;
  }

  protected write(): void {
    void this.withDatabase(async () => {
      const marker = Array.from(crypto.getRandomValues(new Uint32Array(2)), (part) =>
        part.toString(36),
      ).join('');
      await this.local.write(MARKER, `TK-${marker}`);
      await this.show();
    });
  }

  /** Affiche ce que la base contient réellement, puis l'état du chiffrement. */
  private async show(): Promise<void> {
    const stored = await this.local.read(MARKER);
    this.value.set(stored === null ? 'Aucune valeur enregistrée' : `Valeur retrouvée : ${stored}`);
    this.proof.set(await this.local.encryptionProof());
  }

  private async withDatabase(operation: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set(null);
    try {
      await operation();
    } catch {
      this.value.set('Valeur non lue');
      this.proof.set({ headerIsPlain: null, opensOnlyWithKey: null });
      this.error.set(DATABASE_ERROR);
    } finally {
      this.busy.set(false);
    }
  }
}

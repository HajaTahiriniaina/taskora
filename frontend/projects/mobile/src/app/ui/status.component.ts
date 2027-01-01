import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { NavController } from '@ionic/angular';
import { IconComponent } from '@taskora/core/icon.component';

import { DeviceEvents } from '../core/device-events';
import { formatSyncTime } from '../core/format';
import { SessionService } from '../core/session.service';
import { SyncProblem, SyncService } from '../core/sync.service';

const PROBLEMS: Record<SyncProblem, string> = {
  offline: 'Hors ligne',
  'outdated-server': 'Le serveur doit être mis à jour pour envoyer les tableaux à l’application',
  refused: 'Mise à jour refusée par le serveur',
  server: 'Mise à jour incomplète, nouvel essai plus tard',
  storage: 'Enregistrement impossible : vérifiez la place libre du téléphone',
};

/** Fraîcheur des données affichées, et ce qui empêche de les mettre à jour. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IconComponent],
  selector: 'tk-status',
  styles: `
    div {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 12px;
      min-height: 36px;
      padding: 6px calc(16px + var(--ion-safe-area-right, 0px)) 6px
        calc(16px + var(--ion-safe-area-left, 0px));
      background: var(--surface-2);
      color: var(--text-2);
      font-size: 0.8125rem;
      line-height: 1.35;
    }
    .alert {
      background: var(--warning-bg);
      color: var(--warning-text);
    }
    p {
      flex: 1;
      min-width: 12rem;
      margin: 0;
    }
    .tk-button {
      background: transparent;
      border: 1px solid currentColor;
      color: inherit;
    }
  `,
  template: `
    <div [class.alert]="alert()">
      <tk-icon [name]="alert() ? 'zap' : 'clock'" [size]="15" />
      <p role="status" data-testid="sync-status">{{ text() }}</p>
      @if (session.expired()) {
        <button type="button" class="tk-button" data-testid="sync-reconnect" (click)="reconnect()">
          Se reconnecter
        </button>
      }
    </div>
  `,
})
export class StatusComponent {
  /** Dernière fois où le serveur a confirmé ce qui est affiché (ms). */
  readonly syncedAt = input<null | number>(null);
  protected readonly session = inject(SessionService);
  private readonly device = inject(DeviceEvents);
  private readonly sync = inject(SyncService);
  private readonly problem = computed(() => {
    if (this.session.expired()) {
      return 'Reconnectez-vous pour mettre à jour vos tableaux';
    }
    const problem = this.device.online() ? this.sync.problem() : 'offline';
    return problem && PROBLEMS[problem];
  });
  protected readonly alert = computed(() => this.problem() !== null);
  protected readonly text = computed(() => {
    const at = this.syncedAt();
    const time = at === null ? null : formatSyncTime(at);
    const problem = this.problem();
    if (problem) {
      return time ? `${problem}. Données synchronisées ${time}.` : `${problem}.`;
    }
    if (this.sync.running()) {
      return 'Mise à jour…';
    }
    return time ? `Synchronisé ${time}` : 'Pas encore synchronisé';
  });
  private readonly navigation = inject(NavController);

  protected reconnect(): void {
    void this.navigation.navigateForward('/connexion');
  }
}

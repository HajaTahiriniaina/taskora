import { ChangeDetectionStrategy, Component, inject, output, signal } from '@angular/core';

import { SyncService } from '../core/sync.service';

/** Base du téléphone illisible : repartir de zéro, seulement si l'utilisateur le demande. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tk-unreadable',
  template: `
    <section class="tk-state" role="alert" data-testid="storage-unreadable">
      <h2>Données du téléphone illisibles</h2>
      <p>
        Les tableaux gardés sur ce téléphone ne peuvent plus être ouverts. Ils sont intacts sur le
        serveur : vous pouvez effacer cette copie et la télécharger de nouveau, sans vous
        reconnecter. Les fichiers gardés hors ligne seront à reprendre.
      </p>
      @if (failed()) {
        <p class="tk-error" data-testid="storage-error">
          L’effacement a échoué. Réessayez, ou effacez les données de l’application dans les
          réglages Android.
        </p>
      }
      <button
        type="button"
        class="tk-button strong"
        data-testid="storage-reset"
        [disabled]="busy()"
        (click)="reset()"
      >
        Effacer et resynchroniser
      </button>
      <button
        type="button"
        class="tk-button"
        data-testid="storage-retry"
        [disabled]="busy()"
        (click)="retried.emit()"
      >
        Réessayer
      </button>
    </section>
  `,
})
export class UnreadableComponent {
  readonly retried = output();
  protected readonly busy = signal(false);
  protected readonly failed = signal(false);
  private readonly sync = inject(SyncService);

  protected async reset(): Promise<void> {
    this.busy.set(true);
    this.failed.set(false);
    try {
      await this.sync.resetAndSync();
    } catch {
      this.failed.set(true);
    } finally {
      this.busy.set(false);
    }
  }
}

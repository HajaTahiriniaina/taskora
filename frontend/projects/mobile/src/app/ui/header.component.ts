import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { IonButtons, IonToolbar } from '@ionic/angular';
import { IconComponent } from '@taskora/core/icon.component';

import { SyncService } from '../core/sync.service';

/** Barre du haut : retour, titre, mise à jour. Le reste est fourni par la page. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IconComponent, IonButtons, IonToolbar],
  selector: 'tk-header',
  styles: `
    h1 {
      margin: 0;
      padding: 0 8px;
      font-size: 1.15rem;
      font-weight: 700;
      line-height: 1.25;
      display: -webkit-box;
      overflow: hidden;
      overflow-wrap: anywhere;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
    }
    .busy tk-icon {
      animation: tk-turn 1s linear infinite;
    }
    @keyframes tk-turn {
      to {
        transform: rotate(360deg);
      }
    }
  `,
  template: `
    <ion-toolbar>
      @if (backId()) {
        <ion-buttons slot="start">
          <button
            type="button"
            class="tk-icon-button"
            aria-label="Retour"
            [attr.data-testid]="backId()"
            (click)="back.emit()"
          >
            <tk-icon name="chevronLeft" [size]="26" />
          </button>
        </ion-buttons>
      }
      <h1 [attr.data-testid]="titleId()">{{ title() }}</h1>
      <ion-buttons slot="end">
        @if (refresh()) {
          <button
            type="button"
            class="tk-icon-button"
            [class.busy]="sync.running()"
            [attr.aria-label]="sync.running() ? 'Mise à jour en cours' : 'Mettre à jour'"
            data-testid="sync-now"
            (click)="refreshed.emit()"
          >
            <tk-icon name="restore" [size]="21" />
          </button>
        }
        <ng-content />
      </ion-buttons>
    </ion-toolbar>
  `,
})
export class HeaderComponent {
  readonly back = output();
  /** `data-testid` du bouton retour ; absent : premier écran. */
  readonly backId = input<null | string>(null);
  readonly refresh = input(false);
  readonly refreshed = output();
  readonly title = input.required<string>();
  readonly titleId = input<null | string>(null);
  protected readonly sync = inject(SyncService);
}

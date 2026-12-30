import { Component } from '@angular/core';
import { IonContent, IonHeader, IonTitle, IonToolbar } from '@ionic/angular';

/** Page d'attente du squelette, remplacée par la connexion au lot 0. */
@Component({
  imports: [IonContent, IonHeader, IonTitle, IonToolbar],
  selector: 'tk-waiting',
  template: `
    <ion-header>
      <ion-toolbar>
        <ion-title>Taskora</ion-title>
      </ion-toolbar>
    </ion-header>
    <ion-content class="ion-padding">
      <p role="status">Application en préparation.</p>
    </ion-content>
  `,
})
export class WaitingComponent {}

import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

import { LegalLinksComponent } from '../../shared/legal-links.component';
import { LogoComponent } from '../../shared/logo.component';
import { legalValues } from './legal-values';

@Component({
  imports: [RouterLink, LegalLinksComponent, LogoComponent],
  selector: 'tk-legal-notice',
  styleUrl: './legal.scss',
  template: `
    <div class="legal">
      <header>
        <tk-logo />
        <a routerLink="/"><span aria-hidden="true">← </span>Retour à l’accueil</a>
      </header>
      <main>
        <h1>Mentions légales</h1>

        <h2>Éditeur</h2>
        <dl>
          <div>
            <dt>Nom</dt>
            <dd>{{ values().editorName }}</dd>
          </div>
          <div>
            <dt>Adresse</dt>
            <dd>{{ values().editorAddress }}</dd>
          </div>
          <div>
            <dt>Contact</dt>
            <dd>{{ values().contactEmail }}</dd>
          </div>
          <div>
            <dt>Directeur de la publication</dt>
            <dd>{{ values().publicationDirector }}</dd>
          </div>
        </dl>

        <h2>Hébergeur</h2>
        <dl>
          <div>
            <dt>Nom</dt>
            <dd>{{ values().hostName }}</dd>
          </div>
          <div>
            <dt>Adresse</dt>
            <dd>{{ values().hostAddress }}</dd>
          </div>
          <div>
            <dt>Contact</dt>
            <dd>{{ values().hostContact }}</dd>
          </div>
        </dl>
      </main>
      <footer><tk-legal-links /></footer>
    </div>
  `,
})
export class LegalNoticeComponent {
  values = legalValues();
}

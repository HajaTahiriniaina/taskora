import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

import { LegalLinksComponent } from '../../shared/legal-links.component';
import { LogoComponent } from '../../shared/logo.component';
import { legalValues } from './legal-values';

/** Page « Confidentialité » (SC-PROD-603) : son texte décrit le code ; le tenir à jour avec lui. */
@Component({
  imports: [RouterLink, LegalLinksComponent, LogoComponent],
  selector: 'tk-privacy',
  styleUrl: './legal.scss',
  templateUrl: './privacy.component.html',
})
export class PrivacyComponent {
  values = legalValues();
}

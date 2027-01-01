import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { IonButton, IonContent, IonInput, NavController } from '@ionic/angular';
import { PublicUrls } from '@taskora/core/server-address';

import { ExternalLinks } from '../../core/external-links';
import { loginErrorMessage } from '../../core/login-error';
import { SERVER_URL } from '../../core/server-url';
import { SessionService } from '../../core/session.service';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IonButton, IonContent, IonInput],
  selector: 'tk-login',
  styleUrl: './login.page.scss',
  templateUrl: './login.page.html',
})
export class LoginPage {
  protected readonly busy = signal(false);
  protected readonly session = inject(SessionService);
  protected readonly email = signal(this.session.account()?.email ?? '');
  private readonly failure = signal<null | string>(null);
  protected readonly message = computed(
    () =>
      this.failure() ??
      (this.session.erasureFailed()
        ? 'L’effacement des données locales est incomplet. Effacez les données de l’application dans les réglages Android.'
        : null),
  );
  protected readonly password = signal('');
  protected readonly server = inject(SERVER_URL);
  private readonly links = inject(ExternalLinks);
  private readonly navigation = inject(NavController);
  private readonly publicUrls = inject(PublicUrls);

  protected back(): void {
    void this.navigation.navigateBack('/tableaux');
  }

  protected openSettings(): void {
    void this.navigation.navigateForward('/reglages');
  }

  protected register(): void {
    void this.links.open(this.publicUrls.link('/register')).catch(() => undefined);
  }

  protected async submit(): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.failure.set(null);
    try {
      await this.session.login(this.email(), this.password());
      this.password.set('');
      await this.navigation.navigateRoot('/tableaux', { replaceUrl: true });
    } catch (error) {
      this.failure.set(loginErrorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected value(event: Event): string {
    return String((event as CustomEvent<{ value?: null | string }>).detail.value ?? '');
  }
}

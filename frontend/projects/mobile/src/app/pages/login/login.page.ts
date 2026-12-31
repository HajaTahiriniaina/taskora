import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import {
  IonButton,
  IonContent,
  IonHeader,
  IonInput,
  IonTitle,
  IonToolbar,
  NavController,
} from '@ionic/angular';

import { loginErrorMessage } from '../../core/login-error';
import { SessionService } from '../../core/session.service';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IonButton, IonContent, IonHeader, IonInput, IonTitle, IonToolbar],
  selector: 'tk-login',
  templateUrl: './login.page.html',
})
export class LoginPage {
  protected readonly busy = signal(false);
  protected readonly email = signal('');
  protected readonly session = inject(SessionService);
  private readonly failure = signal<null | string>(null);
  protected readonly message = computed(
    () =>
      this.failure() ??
      (this.session.erasureFailed()
        ? 'L’effacement des données locales est incomplet. Effacez les données de l’application dans les réglages Android.'
        : null),
  );
  protected readonly password = signal('');
  private readonly navigation = inject(NavController);

  protected openControl(): void {
    void this.navigation.navigateForward('/controle');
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
      await this.navigation.navigateRoot('/compte', { replaceUrl: true });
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

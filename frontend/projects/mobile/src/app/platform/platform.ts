import { Provider } from '@angular/core';

import { CapacitorDeviceEvents } from '../core/capacitor-device-events';
import { CapacitorFileStore } from '../core/capacitor-file-store';
import { CapacitorLocalStore } from '../core/capacitor-local-store';
import { CapacitorSecureStore } from '../core/capacitor-secure-store';
import { DeviceEvents } from '../core/device-events';
import { CapacitorExternalLinks, ExternalLinks } from '../core/external-links';
import { FileStore } from '../core/file-store';
import { LocalStore } from '../core/local-store';
import { SecureStore } from '../core/secure-store';

/**
 * Stockages du téléphone. La configuration `browser` d'angular.json remplace ce fichier, à la
 * construction, par celui du mode essai navigateur : aucun choix n'est fait à l'exécution.
 */
export const platformProviders: Provider[] = [
  { provide: SecureStore, useExisting: CapacitorSecureStore },
  { provide: LocalStore, useExisting: CapacitorLocalStore },
  { provide: FileStore, useExisting: CapacitorFileStore },
  { provide: DeviceEvents, useExisting: CapacitorDeviceEvents },
  { provide: ExternalLinks, useExisting: CapacitorExternalLinks },
];

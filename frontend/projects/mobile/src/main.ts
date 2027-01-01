import { bootstrapApplication } from '@angular/platform-browser';

import { App } from './app/app';
import { appConfig } from './app/app.config';
import { restrictNetwork } from './app/core/content-security';
import { configuredServerUrl } from './app/core/server-url';

restrictNetwork(configuredServerUrl());
bootstrapApplication(App, appConfig).catch((err) => console.error(err));

import type { CapacitorConfig } from '@capacitor/cli';

// Lu depuis frontend/ : la CLI trouve les plugins dans le package.json du dossier courant.
const config: CapacitorConfig = {
  android: {
    path: 'projects/mobile/android',
  },
  appId: 'com.taskora.app',
  appName: 'Taskora',
  // Obligatoire : en debug, Capacitor écrit dans logcat les arguments des appels de plugins,
  // donc le jeton et la clé de la base.
  loggingBehavior: 'none',
  plugins: {
    CapacitorSQLite: {
      androidBiometric: {
        biometricAuth: false,
      },
      androidIsEncryption: true,
      iosBiometric: {
        biometricAuth: false,
      },
      iosIsEncryption: true,
    },
    // Fond clair : icônes sombres dans les barres système, même avec le thème sombre du téléphone.
    SystemBars: {
      style: 'LIGHT',
    },
  },
  server: {
    androidScheme: 'https',
  },
  webDir: 'dist/mobile/browser',
};

export default config;

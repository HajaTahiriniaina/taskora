// Réglages du projet Android qui protègent les données du téléphone.
import { readRepoFile } from '../../testing/repo-files';

const MAIN = 'projects/mobile/android/app/src/main';

describe('Projet Android', () => {
  it('SC-MOB-050 une autre application ne peut recevoir qu’un fichier gardé volontairement', () => {
    const paths = readRepoFile(`${MAIN}/res/xml/file_paths.xml`);

    expect(paths.match(/<[a-z]+-path\b[^>]*>/g)).toEqual([
      '<files-path name="pieces-jointes" path="taskora/kept/" />',
    ]);
    const manifest = readRepoFile(`${MAIN}/AndroidManifest.xml`);
    const provider = /<provider[\s\S]*?<\/provider>/.exec(manifest)![0];
    expect(provider).toContain('android:exported="false"');
    expect(manifest.match(/<provider/g)).toHaveLength(1);
  });

  it('SC-MOB-050 base et fichiers exclus de la sauvegarde et du transfert Android', () => {
    const manifest = readRepoFile(`${MAIN}/AndroidManifest.xml`);
    expect(manifest).toContain('android:allowBackup="false"');
    expect(manifest).toContain('android:fullBackupContent="false"');

    const rules = readRepoFile(`${MAIN}/res/xml/data_extraction_rules.xml`);
    for (const section of ['cloud-backup', 'device-transfer']) {
      const body = new RegExp(`<${section}[^>]*>([\\s\\S]*?)</${section}>`).exec(rules)![1];
      expect(body).not.toContain('<include');
      for (const domain of ['root', 'file', 'database', 'sharedpref', 'external']) {
        expect(body).toMatch(new RegExp(`<exclude[^>]*domain="${domain}"`));
      }
    }
  });

  it('SC-MOB-050 version « essai » de la CI : la release, avec seulement le HTTP vers localhost en plus', () => {
    const gradle = readRepoFile('projects/mobile/android/app/build.gradle');
    const essai = /\n {8}essai \{([\s\S]*?)\n {8}\}/.exec(gradle)![1];

    expect(
      essai
        .split('\n')
        .map((line) => line.trim())
        .filter((line) => line && !line.startsWith('//')),
    ).toEqual(['initWith release', "matchingFallbacks = ['release']"]);
    expect(gradle).toContain("essai.manifest.srcFile 'src/debug/AndroidManifest.xml'");
    expect(gradle).not.toMatch(/debuggable/);
  });
});

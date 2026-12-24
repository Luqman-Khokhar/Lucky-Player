const fs = require('fs');
const path = require('path');
const { AndroidConfig, withAndroidManifest, withDangerousMod } = require('expo/config-plugins');

/**
 * Keeps the vault out of Android backup and device transfer. The rules only ever include shared preferences (minus
 * SecureStore, as expo-secure-store asks), so no app file is copied; the vault also lives in the no-backup folder.
 */
const RULES = `<include domain="sharedpref" path="."/>
  <exclude domain="sharedpref" path="SecureStore"/>`;

const FILES = {
  'vault_backup_rules.xml': `<?xml version="1.0" encoding="utf-8"?>
<full-backup-content>
  ${RULES}
</full-backup-content>
`,
  'vault_data_extraction_rules.xml': `<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
  <cloud-backup>
  ${RULES}
  </cloud-backup>
  <device-transfer>
  ${RULES}
  </device-transfer>
</data-extraction-rules>
`,
};

module.exports = function withVaultBackupRules(config) {
  const withRules = withDangerousMod(config, [
    'android',
    (modConfig) => {
      const dir = path.join(modConfig.modRequest.platformProjectRoot, 'app/src/main/res/xml');
      fs.mkdirSync(dir, { recursive: true });
      for (const [name, content] of Object.entries(FILES)) fs.writeFileSync(path.join(dir, name), content);
      return modConfig;
    },
  ]);
  return withAndroidManifest(withRules, (modConfig) => {
    const application = AndroidConfig.Manifest.getMainApplicationOrThrow(modConfig.modResults);
    application.$['android:fullBackupContent'] = '@xml/vault_backup_rules';
    application.$['android:dataExtractionRules'] = '@xml/vault_data_extraction_rules';
    return modConfig;
  });
};

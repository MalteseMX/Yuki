const { withAndroidManifest } = require('expo/config-plugins');

const REMOVED_PERMISSIONS = [
  'android.permission.RECORD_AUDIO',
  'android.permission.SYSTEM_ALERT_WINDOW',
];

/**
 * Strips unused sensitive Android permissions using `tools:node="remove"` so Gradle
 * Manifest Merger also excludes them if declared by transitive dependencies.
 */
module.exports = function withAndroidPermissions(config) {
  return withAndroidManifest(config, (cfg) => {
    const manifest = cfg.modResults.manifest || {};
    manifest.$ = {
      ...(manifest.$ || {}),
      'xmlns:tools': 'http://schemas.android.com/tools',
    };

    const list = Array.isArray(manifest['uses-permission']) ? manifest['uses-permission'] : [];

    for (const permission of REMOVED_PERMISSIONS) {
      const idx = list.findIndex((entry) => entry?.$?.['android:name'] === permission);
      const nextEntry = {
        $: {
          'android:name': permission,
          'tools:node': 'remove',
        },
      };
      if (idx >= 0) {
        list[idx] = nextEntry;
      } else {
        list.push(nextEntry);
      }
    }

    manifest['uses-permission'] = list;
    cfg.modResults.manifest = manifest;
    return cfg;
  });
};

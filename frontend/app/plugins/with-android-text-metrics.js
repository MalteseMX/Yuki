const fs = require('fs');
const path = require('path');
const { withAndroidStyles, withDangerousMod } = require('expo/config-plugins');

const V35_STYLES_XML = `<resources>
  <style name="Widget.Yuki.TextView" parent="Widget.AppCompat.TextView">
    <item name="android:includeFontPadding">false</item>
    <item name="android:elegantTextHeight">false</item>
    <item name="android:fallbackLineSpacing">false</item>
    <item name="android:useLocalePreferredLineHeightForMinimum">false</item>
    <item name="android:useBoundsForWidth">false</item>
  </style>
  <style name="Widget.Yuki.EditText" parent="Widget.AppCompat.EditText">
    <item name="android:includeFontPadding">false</item>
    <item name="android:elegantTextHeight">false</item>
    <item name="android:fallbackLineSpacing">false</item>
    <item name="android:useLocalePreferredLineHeightForMinimum">false</item>
    <item name="android:useBoundsForWidth">false</item>
    <item name="android:background">@android:color/transparent</item>
    <item name="android:padding">0dp</item>
    <item name="android:minHeight">0dp</item>
  </style>
</resources>
`;

function upsertStyle(styles, nextStyle) {
  const idx = styles.findIndex((s) => s?.$?.name === nextStyle.$.name);
  if (idx >= 0) {
    styles[idx] = nextStyle;
  } else {
    styles.unshift(nextStyle);
  }
}

function upsertItem(items, name, value, extraAttrs = {}) {
  const next = { $: { name, ...extraAttrs }, _: value };
  const idx = items.findIndex((item) => item?.$?.name === name);
  if (idx >= 0) {
    items[idx] = next;
  } else {
    items.push(next);
  }
}

/**
 * Normalizes Android 15+ (targetSdk >= 35) & HyperOS/MIUI TextView/EditText font metrics
 * so ReactEditText and Fabric's TextLayoutManager compute identical line heights and
 * zero hidden 9-patch padding (see facebook/react-native#52775 & #53286).
 */
module.exports = function withAndroidTextMetrics(config) {
  config = withAndroidStyles(config, (cfg) => {
    const resources = cfg.modResults.resources || {};
    resources.$ = {
      ...(resources.$ || {}),
      'xmlns:tools': 'http://schemas.android.com/tools',
    };
    resources.style = resources.style || [];

    upsertStyle(resources.style, {
      $: { name: 'Widget.Yuki.EditText', parent: 'Widget.AppCompat.EditText' },
      item: [
        { $: { name: 'android:includeFontPadding' }, _: 'false' },
        { $: { name: 'android:elegantTextHeight' }, _: 'false' },
        { $: { name: 'android:fallbackLineSpacing', 'tools:targetApi': 'p' }, _: 'false' },
        { $: { name: 'android:background' }, _: '@android:color/transparent' },
        { $: { name: 'android:padding' }, _: '0dp' },
        { $: { name: 'android:minHeight' }, _: '0dp' },
      ],
    });

    upsertStyle(resources.style, {
      $: { name: 'Widget.Yuki.TextView', parent: 'Widget.AppCompat.TextView' },
      item: [
        { $: { name: 'android:includeFontPadding' }, _: 'false' },
        { $: { name: 'android:elegantTextHeight' }, _: 'false' },
        { $: { name: 'android:fallbackLineSpacing', 'tools:targetApi': 'p' }, _: 'false' },
      ],
    });

    const appTheme = resources.style.find((s) => s?.$?.name === 'AppTheme');
    if (appTheme) {
      appTheme.item = appTheme.item || [];
      upsertItem(appTheme.item, 'android:editTextBackground', '@android:color/transparent');
      upsertItem(appTheme.item, 'android:textViewStyle', '@style/Widget.Yuki.TextView');
      upsertItem(appTheme.item, 'android:editTextStyle', '@style/Widget.Yuki.EditText');
      upsertItem(appTheme.item, 'editTextStyle', '@style/Widget.Yuki.EditText');
    }

    cfg.modResults.resources = resources;
    return cfg;
  });

  config = withDangerousMod(config, [
    'android',
    async (cfg) => {
      const dir = path.join(
        cfg.modRequest.platformProjectRoot,
        'app/src/main/res/values-v35',
      );
      fs.mkdirSync(dir, { recursive: true });
      fs.writeFileSync(path.join(dir, 'styles.xml'), V35_STYLES_XML, 'utf8');
      return cfg;
    },
  ]);

  return config;
};

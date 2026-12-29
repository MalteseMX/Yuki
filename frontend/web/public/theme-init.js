(function () {
  try {
    var pref = window.localStorage.getItem('yuki_theme_preference');
    var meta = document.querySelector('meta[name="color-scheme"]');
    if (!meta) return;
    if (pref === 'light' || pref === 'dark') {
      meta.setAttribute('content', pref);
    } else {
      meta.setAttribute('content', 'light dark');
    }
  } catch (_) {}
})();

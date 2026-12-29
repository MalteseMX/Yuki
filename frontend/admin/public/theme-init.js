(function () {
  try {
    var stored = window.localStorage.getItem('color-scheme')
    if (stored === 'light' || stored === 'dark') {
      var meta = document.querySelector('meta[name="color-scheme"]')
      if (meta) {
        meta.setAttribute('content', stored)
      }
    }
  } catch {
    // Ignore storage access errors in restricted browsing contexts.
  }
})()

// Runs before the page paints so there is no flash of the wrong colour theme.
(function () {
  try {
    var pref = localStorage.getItem('wp-theme') || 'light';
    var dark = pref === 'dark' || (pref === 'system' && matchMedia('(prefers-color-scheme: dark)').matches);
    document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
  } catch (e) { /* storage blocked: the CSS default (light) applies */ }
})();

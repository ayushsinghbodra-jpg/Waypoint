// Traditional Indian ornaments drawn as SVG (mandala, paisley, lotus, diya, dividers) plus the small
// animations that go with them. All shapes are built from constant markup; colours come from CSS classes
// (the Content-Security-Policy forbids inline <style> and style="" attributes, so nothing here uses them).

const NS = 'http://www.w3.org/2000/svg';

function svg(viewBox, cls, label) {
  const el = document.createElementNS(NS, 'svg');
  el.setAttribute('viewBox', viewBox);
  el.setAttribute('class', cls);
  if (label) { el.setAttribute('role', 'img'); el.setAttribute('aria-label', label); } else { el.setAttribute('aria-hidden', 'true'); }
  return el;
}

function wrap(el, markup) {
  el.innerHTML = markup;
  return el;
}

/** A large mandala: petal rings, a dotted ring and a star, centred in a 520x520 box. */
export function mandala(cls = 'mandala') {
  let petalsA = '', petalsB = '', petalsC = '', dots = '', rays = '';
  for (let i = 0; i < 12; i++) petalsA += `<path class="m-fill-a m-line" d="M0-58C20-98 20-140 0-172C-20-140-20-98 0-58Z" transform="rotate(${i * 30})"/>`;
  for (let i = 0; i < 12; i++) petalsB += `<path class="m-fill-b m-line" d="M0-62C10-86 10-110 0-130C-10-110-10-86 0-62Z" transform="rotate(${i * 30 + 15})"/>`;
  for (let i = 0; i < 24; i++) petalsC += `<path class="m-fill-c m-line" d="M0-182C9-204 9-226 0-244C-9-226-9-204 0-182Z" transform="rotate(${i * 15})"/>`;
  for (let i = 0; i < 48; i++) dots += `<circle class="m-dot" cx="0" cy="-252" r="2.6" transform="rotate(${i * 7.5})"/>`;
  for (let i = 0; i < 8; i++) rays += `<path class="m-line m-fill-b" d="M0-22L7-38L0-54L-7-38Z" transform="rotate(${i * 45})"/>`;
  return wrap(svg('-260 -260 520 520', cls), `
    <circle class="m-line" r="256" fill="none" stroke-dasharray="2 6"/>
    <circle class="m-line" r="176" fill="none"/>
    <circle class="m-line" r="248" fill="none"/>
    ${petalsC}${petalsA}${petalsB}${dots}
    <circle class="m-fill-d m-line" r="30"/>${rays}
    <circle class="m-dot" r="8"/>`);
}

/** A paisley (the "mango" motif). */
export function paisley(cls = 'paisley') {
  return wrap(svg('0 0 64 72', cls), `
    <path class="p-body" d="M30 3C52 3 63 26 55 47C48 64 28 71 14 62C-3 51 2 28 20 24C32 21 40 30 36 40C33 48 24 49 21 43C25 43 27 40 26 36C24 31 17 32 14 38C10 48 20 60 33 56C47 52 54 36 47 22C42 13 33 9 24 12C26 7 28 3 30 3Z"/>
    <circle class="p-dot" cx="46" cy="22" r="2.6"/><circle class="p-dot" cx="49" cy="33" r="2"/><circle class="p-dot" cx="43" cy="44" r="1.8"/>`);
}

/** A lotus: three layers of petals. Used for the logo and small accents. */
export function lotus(cls = 'lotus') {
  return wrap(svg('-32 -28 64 52', cls), `
    <path class="l-back" d="M0 18C-18 12-30 0-30-12C-18-8-8-2 0 18Z"/><path class="l-back" d="M0 18C18 12 30 0 30-12C18-8 8-2 0 18Z"/>
    <path class="l-mid" d="M0 20C-14 14-22 0-18-18C-8-12-2-4 0 20Z"/><path class="l-mid" d="M0 20C14 14 22 0 18-18C8-12 2-4 0 20Z"/>
    <path class="l-front" d="M0 21C-9 12-10-6 0-22C10-6 9 12 0 21Z"/>`);
}

/** A small oil lamp whose flame flickers. */
export function diya(cls = 'diya') {
  return wrap(svg('0 0 40 36', cls), `
    <path class="d-flame" d="M20 2C25 8 27 12 24 16C23 18 21 19 20 19C19 19 17 18 16 16C13 12 16 8 20 2Z"/>
    <path class="d-flame-core" d="M20 9C22 12 22.5 14 21 16C20.5 16.7 19.5 16.7 19 16C17.5 14 18 12 20 9Z"/>
    <path class="d-bowl" d="M3 21C3 21 9 20 20 20C31 20 37 21 37 21C37 29 30 34 20 34C10 34 3 29 3 21Z"/>
    <path class="d-rim" d="M3 21C12 23 28 23 37 21"/>`);
}

/** A thin ornamental rule with a diamond and dots in the middle. */
export function divider(cls = 'divider') {
  return wrap(svg('0 0 320 24', cls), `
    <path class="dv-line" d="M0 12H128M192 12H320"/>
    <path class="dv-diamond" d="M160 2L172 12L160 22L148 12Z"/>
    <circle class="dv-dot" cx="138" cy="12" r="3"/><circle class="dv-dot" cx="182" cy="12" r="3"/>
    <circle class="dv-dot" cx="128" cy="12" r="2"/><circle class="dv-dot" cx="192" cy="12" r="2"/>
    <circle class="dv-dot-fill" cx="160" cy="12" r="3"/>`);
}

/** A quarter-mandala for the corners of the main card. */
export function corner(cls = 'corner') {
  return wrap(svg('0 0 64 64', cls), `
    <path class="c-line" d="M2 62V2H62"/>
    <path class="c-fill" d="M2 2Q26 4 30 30Q4 26 2 2Z"/>
    <path class="c-line" d="M2 2Q30 6 34 34Q6 30 2 2Z"/>
    <circle class="c-dot" cx="38" cy="10" r="2.4"/><circle class="c-dot" cx="10" cy="38" r="2.4"/><circle class="c-dot" cx="46" cy="4" r="1.6"/><circle class="c-dot" cx="4" cy="46" r="1.6"/>`);
}

const PETAL_COLOURS = ['petal-a', 'petal-b', 'petal-c', 'petal-d'];

/** A burst of marigold petals from the middle of an element: a small celebration. */
export function petalBurst(origin, count = 22) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const box = origin.getBoundingClientRect();
  const layer = document.createElement('div');
  layer.className = 'petal-layer';
  layer.setAttribute('aria-hidden', 'true');
  for (let i = 0; i < count; i++) {
    const petal = document.createElement('span');
    petal.className = `petal ${PETAL_COLOURS[i % PETAL_COLOURS.length]}`;
    const angle = (Math.PI * 2 * i) / count + Math.random() * 0.5;
    const distance = 90 + Math.random() * 190;
    petal.style.setProperty('--x0', `${box.left + box.width / 2}px`);
    petal.style.setProperty('--y0', `${box.top + Math.min(box.height / 2, 120)}px`);
    petal.style.setProperty('--dx', `${Math.cos(angle) * distance}px`);
    petal.style.setProperty('--dy', `${Math.sin(angle) * distance - 40}px`);
    petal.style.setProperty('--fall', `${120 + Math.random() * 160}px`);
    petal.style.setProperty('--rot', `${Math.round(Math.random() * 540 - 270)}deg`);
    petal.style.setProperty('--delay', `${Math.round(Math.random() * 120)}ms`);
    layer.append(petal);
  }
  document.body.append(layer);
  setTimeout(() => layer.remove(), 2200);
}

/** Moves decorations slightly with the mouse: sets --mx and --my (-1..1) on the root. */
export function parallax(root) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches || !matchMedia('(pointer: fine)').matches) return () => {};
  const onMove = (e) => {
    const r = root.getBoundingClientRect();
    root.style.setProperty('--mx', (((e.clientX - r.left) / r.width) * 2 - 1).toFixed(3));
    root.style.setProperty('--my', (((e.clientY - r.top) / r.height) * 2 - 1).toFixed(3));
  };
  root.addEventListener('pointermove', onMove);
  return () => root.removeEventListener('pointermove', onMove);
}

/** Tilts a card towards the pointer. */
export function tilt(el, max = 6) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches || !matchMedia('(pointer: fine)').matches) return;
  el.addEventListener('pointermove', (e) => {
    const r = el.getBoundingClientRect();
    el.style.setProperty('--ry', `${(((e.clientX - r.left) / r.width) * 2 - 1) * max}deg`);
    el.style.setProperty('--rx', `${(((e.clientY - r.top) / r.height) * 2 - 1) * -max}deg`);
  });
  el.addEventListener('pointerleave', () => { el.style.setProperty('--rx', '0deg'); el.style.setProperty('--ry', '0deg'); });
}

/** Fades elements with class .reveal in as they scroll into view (staggered by their order). */
export function reveal(root) {
  const items = [...root.querySelectorAll('.reveal')];
  if (!items.length) return () => {};
  if (!('IntersectionObserver' in window) || matchMedia('(prefers-reduced-motion: reduce)').matches) {
    items.forEach((el) => el.classList.add('in-view'));
    return () => {};
  }
  const observer = new IntersectionObserver((entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      const index = Number(entry.target.dataset.order || 0);
      entry.target.style.setProperty('--delay', `${Math.min(index, 8) * 70}ms`);
      entry.target.classList.add('in-view');
      observer.unobserve(entry.target);
    }
  }, { threshold: 0.05, rootMargin: '0px 0px 12% 0px' });
  items.forEach((el, i) => { el.dataset.order = String(i % 6); observer.observe(el); });
  const showAll = () => items.forEach((el) => el.classList.add('in-view'));
  addEventListener('beforeprint', showAll);                    // a printout must never be missing sections
  return () => { observer.disconnect(); removeEventListener('beforeprint', showAll); };
}

/** The Devanagari numeral for 1-9, for the "how it works" steps. */
export const DEVANAGARI = ['०', '१', '२', '३', '४', '५', '६', '७', '८', '९'];

/** Greeting for the time of day (Hindi). */
export function greeting(date = new Date()) {
  const h = date.getHours();
  if (h < 12) return 'सुप्रभात';      // good morning
  if (h < 17) return 'नमस्ते';        // hello
  return 'शुभ संध्या';                 // good evening
}

import { lotus } from '../ornaments.js';
import { h } from '../util.js';

export function render() {
  return { el: h('section', { class: 'container notfound' },
    h('div', { class: 'art', 'aria-hidden': 'true' }, lotus()),
    h('div', { class: 'code404' }, '404'),
    h('h1', null, 'This page does not exist'),
    h('p', { class: 'hi-sub', lang: 'hi' }, 'यह पृष्ठ नहीं मिला'),
    h('p', { class: 'muted' }, 'The link may be mistyped, or the page was moved.'),
    h('a', { class: 'btn btn-primary btn-lg', href: '#/' }, 'Back to the homepage')) };
}

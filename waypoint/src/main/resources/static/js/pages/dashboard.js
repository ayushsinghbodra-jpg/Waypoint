import { api } from '../api.js';
import { icon } from '../icons.js';
import { shortenForm } from '../components/shortenForm.js';
import { openEditModal, openQrModal, openStatsDrawer } from '../components/linkViews.js';
import { greeting } from '../ornaments.js';
import { state } from '../state.js';
import { clear, countUp, debounce, fmtNumber, h, relTime } from '../util.js';
import { badge, barChart, confirmDialog, copyButton, emptyState, errorState, openModal, rangeTabs, skeletonRows, toast } from '../ui.js';

const PAGE_SIZE = 10;

export function render() {
  let query = '';
  let page = 0;
  let range = 30;
  let disposed = false;

  // ---------------------------------------------------------- summary cards
  const numbers = { totalLinks: h('div', { class: 'value' }, '–'), totalClicks: h('div', { class: 'value' }, '–'), activeLinks: h('div', { class: 'value' }, '–'), expiredLinks: h('div', { class: 'value' }, '–') };
  const card = (label, key, ic) => h('div', { class: 'card stat-card' }, h('div', { class: 'label-sm' }, icon(ic), label), numbers[key]);
  const summary = h('div', { class: 'stat-grid' },
    card('Links', 'totalLinks', 'link'), card('Total clicks', 'totalClicks', 'pointer'), card('Active', 'activeLinks', 'activity'), card('Expired', 'expiredLinks', 'clock'));

  async function loadSummary() {
    try {
      const s = await api.mySummary();
      if (disposed) return;
      for (const key of Object.keys(numbers)) countUp(numbers[key], s[key]);
    } catch (e) { toast(e.message, 'error'); }
  }

  // ---------------------------------------------------------- chart
  const chartHost = h('div', null, skeletonRows(3));
  async function loadChart() {
    try {
      const points = await api.myClicks(range);
      if (disposed) return;
      clear(chartHost).append(barChart(points));
    } catch (e) { clear(chartHost).append(errorState(e.message, loadChart)); }
  }
  const chartCard = h('div', { class: 'card' },
    h('div', { class: 'card-title' }, h('h2', null, 'Clicks'), rangeTabs([{ value: 7, label: '7 days' }, { value: 30, label: '30 days' }, { value: 90, label: '90 days' }], range, (v) => { range = v; loadChart(); })),
    chartHost);

  // ---------------------------------------------------------- links table
  const listHost = h('div', null, skeletonRows(5));
  const pager = h('div', { class: 'pagination', hidden: true });

  async function loadLinks() {
    clear(listHost).append(skeletonRows(Math.min(PAGE_SIZE, 5)));
    pager.hidden = true;
    try {
      const data = await api.myLinks({ q: query, page, size: PAGE_SIZE });
      if (disposed) return;
      if (data.totalPages > 0 && page >= data.totalPages) { page = data.totalPages - 1; return loadLinks(); }
      clear(listHost);
      if (!data.items.length) {
        listHost.append(query
          ? emptyState({ iconName: 'search', title: 'No matching links', text: `Nothing matches “${query}”. Try part of the code or the destination address.` })
          : emptyState({ iconName: 'link', title: 'No links yet', text: 'Create your first short link and it will show up here.',
              action: h('button', { class: 'btn btn-primary', type: 'button', onclick: openCreate }, icon('plus'), 'Create a link') }));
        return;
      }
      listHost.append(h('div', { class: 'table-wrap' }, h('table', { class: 'links' },
        h('thead', null, h('tr', null, h('th', null, 'Short link'), h('th', null, 'Destination'), h('th', { class: 'num' }, 'Clicks'), h('th', null, 'Status'), h('th', null, 'Created'), h('th', null, h('span', { class: 'sr-only' }, 'Actions')))),
        h('tbody', null, data.items.map(row)))));
      pager.hidden = data.totalPages <= 1;
      clear(pager).append(
        h('span', { class: 'muted' }, `${fmtNumber(data.totalItems)} link${data.totalItems === 1 ? '' : 's'} · page ${data.page + 1} of ${data.totalPages}`),
        h('div', { class: 'row' },
          h('button', { class: 'btn btn-ghost btn-sm', type: 'button', disabled: data.page === 0, onclick: () => { page--; loadLinks(); } }, icon('chevronLeft'), 'Previous'),
          h('button', { class: 'btn btn-ghost btn-sm', type: 'button', disabled: data.page + 1 >= data.totalPages, onclick: () => { page++; loadLinks(); } }, 'Next', icon('chevronRight'))));
    } catch (e) { clear(listHost).append(errorState(e.message, loadLinks)); }
  }

  function refreshAll() { loadSummary(); loadChart(); loadLinks(); }

  function row(item) {
    const open = () => openStatsDrawer({ code: item.code, shortUrl: item.shortUrl, item, owned: true, onChanged: refreshAll });
    return h('tr', null,
      h('td', null, h('div', { class: 'link-cell' },
        h('button', { class: 'btn-icon', type: 'button', 'aria-label': `Statistics for ${item.code}`, onclick: open, title: 'Open statistics' }, h('span', { class: 'code' }, item.code)),
        copyButton(item.shortUrl, { label: 'Copy link', iconOnly: true }))),
      h('td', null, h('div', { class: 'dest truncate', title: item.url }, h('a', { href: item.url, target: '_blank', rel: 'noopener noreferrer' }, item.url))),
      h('td', { class: 'num' }, fmtNumber(item.clicks)),
      h('td', null, badge(item.status), item.oneTime ? h('div', { class: 'faint' }, item.consumed ? 'one-time, used' : 'one-time') : item.expiresAt && item.status === 'active' ? h('div', { class: 'faint' }, `expires ${relTime(item.expiresAt)}`) : null),
      h('td', { class: 'muted' }, relTime(item.createdAt)),
      h('td', null, h('div', { class: 'actions' },
        iconButton('chart', `Statistics for ${item.code}`, open),
        iconButton('qr', `QR code for ${item.code}`, () => openQrModal({ code: item.code, shortUrl: item.shortUrl })),
        iconButton('edit', `Edit ${item.code}`, () => openEditModal(item, refreshAll)),
        iconButton('trash', `Delete ${item.code}`, async () => {
          const yes = await confirmDialog({ title: 'Delete this link?', message: `${item.shortUrl} will stop working immediately and its statistics will be removed. This cannot be undone.`, confirmLabel: 'Delete link', danger: true });
          if (!yes) return;
          try { await api.deleteLink(item.code); toast('Link deleted.', 'success'); refreshAll(); } catch (e) { toast(e.message, 'error'); }
        }))));
  }
  const iconButton = (name, label, onclick) => h('button', { class: 'btn-icon', type: 'button', 'aria-label': label, title: label, onclick }, icon(name));

  // ---------------------------------------------------------- search & create
  const search = h('input', { class: 'input', type: 'search', placeholder: 'Search by code or destination', 'aria-label': 'Search your links', autocomplete: 'off' });
  const runSearch = debounce(() => { query = search.value.trim(); page = 0; loadLinks(); }, 300);
  search.addEventListener('input', runSearch);

  function openCreate() {
    const form = shortenForm({ autofocus: true, onCreated: () => refreshAll() });
    openModal({ title: 'Create a link', wide: true, body: form.el });
  }

  const first = (state.user?.name || '').split(' ')[0];
  const el = h('div', { class: 'container' },
    h('div', { class: 'page-head' },
      h('div', null, h('h1', null, h('span', { lang: 'hi' }, greeting()), first ? `, ${first}` : ''), h('p', { class: 'muted' }, 'Everything you have shortened, in one place.')),
      h('button', { class: 'btn btn-primary btn-lg', type: 'button', onclick: openCreate }, icon('plus'), 'New link')),
    h('div', { class: 'stack' },
      summary, chartCard,
      h('div', { class: 'card' },
        h('div', { class: 'card-title' }, h('h2', null, 'Your links'), h('span', { class: 'muted hide-sm' }, 'Press ', h('span', { class: 'kbd' }, '/'), ' to search')),
        h('div', { class: 'toolbar' }, h('div', { class: 'search' }, icon('search'), search)),
        listHost, pager)),
    h('div', { class: 'section' }));

  const onKey = (e) => {
    if (e.key === '/' && !/INPUT|TEXTAREA|SELECT/.test(document.activeElement.tagName) && !document.querySelector('.overlay')) { e.preventDefault(); search.focus(); }
  };
  document.addEventListener('keydown', onKey);
  refreshAll();
  return { el, cleanup: () => { disposed = true; runSearch.cancel(); document.removeEventListener('keydown', onKey); } };
}

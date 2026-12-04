// All server calls. Every request sends X-Requested-With, which the server requires on state-changing
// requests that rely on the login cookie (it is what stops other websites from acting as the user).

export class ApiError extends Error {
  constructor(message, status, retryAfter) {
    super(message);
    this.status = status;
    this.retryAfter = retryAfter;
  }
}

async function request(method, path, body) {
  const headers = { Accept: 'application/json', 'X-Requested-With': 'waypoint' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let res;
  try {
    res = await fetch(path, { method, headers, credentials: 'same-origin', body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError('Cannot reach the server. Check your connection and try again.', 0);
  }
  if (res.status === 204) return null;
  let json = null;
  try { json = await res.json(); } catch { /* not JSON */ }
  if (!res.ok) {
    if (res.status === 429) {
      const wait = Number(res.headers.get('Retry-After')) || 0;
      throw new ApiError(wait ? `You are going too fast. Please wait ${wait} seconds.` : 'You are going too fast. Please wait a moment.', 429, wait);
    }
    throw new ApiError(json?.error?.message || `Something went wrong (${res.status}).`, res.status);
  }
  return json && 'response' in json ? json.response : json;
}

const get = (path) => request('GET', path);
const send = (method, path, body) => request(method, path, body ?? {});
const qs = (params) => {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== '' && v !== undefined && v !== null) q.set(k, v);
  const s = q.toString();
  return s ? `?${s}` : '';
};

export const api = {
  status: () => get('/api/status'),
  shorten: (body) => send('POST', '/api/shorturl', body),
  stats: (code) => get(`/api/shorturl/${encodeURIComponent(code)}/stats`),
  clicks: (code, days) => get(`/api/shorturl/${encodeURIComponent(code)}/clicks?days=${days}`),
  aliasCheck: (alias) => get(`/api/aliases/${encodeURIComponent(alias)}`),
  qrUrl: (code, size) => `/api/shorturl/${encodeURIComponent(code)}/qr.png?size=${size}`,

  session: () => get('/api/auth/session'),
  register: (body) => send('POST', '/api/auth/register', body),
  login: (body) => send('POST', '/api/auth/login', body),
  logout: () => send('POST', '/api/auth/logout'),
  logoutAll: () => send('POST', '/api/auth/logout-all'),
  newApiKey: () => send('POST', '/api/auth/api-key'),

  myLinks: (params) => get(`/api/me/links${qs(params)}`),
  mySummary: () => get('/api/me/summary'),
  myClicks: (days) => get(`/api/me/clicks?days=${days}`),
  updateLink: (code, body) => send('PATCH', `/api/shorturl/${encodeURIComponent(code)}`, body),
  deleteLink: (code) => send('DELETE', `/api/shorturl/${encodeURIComponent(code)}`),
};

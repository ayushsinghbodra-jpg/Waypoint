import { api } from './api.js';
import { navigate } from './router.js';
import { setUser } from './state.js';
import { toast } from './ui.js';

export async function logout() {
  try { await api.logout(); } catch { /* the cookie may already be gone */ }
  setUser(null);
  toast('You have been logged out.', 'success');
  navigate('#/');
}

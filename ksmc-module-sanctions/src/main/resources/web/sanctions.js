// Page « Sanctions » du dashboard : historique, ajout et levée des bannissements et mutes.
export function mount(root, api) {
  let alive = true;
  const el = (tag, props = {}, ...children) => {
    const e = Object.assign(document.createElement(tag), props);
    e.append(...children);
    return e;
  };
  const date = (ms) => new Date(ms).toLocaleString();
  const kind = (s) => (s.type === 'BAN' ? 'Bannissement' : 'Mute');
  const active = (s) => !s.revokedAt && (!s.expiresAt || s.expiresAt > Date.now());
  const error = el('p', { className: 'error', hidden: true });
  error.setAttribute('role', 'alert');
  const content = el('div', { className: 'card' });

  async function run(action) {
    error.hidden = true;
    try {
      await action();
      await refresh();
    } catch (e) {
      error.textContent = e.message;
      error.hidden = false;
    }
  }

  async function call(method, path) {
    const r = await api.fetch(path, { method });
    const body = await r.json().catch(() => null);
    if (!r.ok) throw new Error((body && body.error) || `HTTP ${r.status}`);
    return body;
  }

  const field = (label, input) => el('label', {}, `${label} `, input);
  const type = el('select', {}, el('option', { value: 'bans', textContent: 'Bannir' }), el('option', { value: 'mutes', textContent: 'Rendre muet' }));
  const player = el('input', { required: true, placeholder: 'nom ou UUID' });
  const duration = el('input', { placeholder: 'perm', size: 8, title: '30m, 12h, 7d, 2w ; vide : définitif' });
  const reason = el('input', { maxLength: 300 });
  const form = el('form', { className: 'card' }, field('Action', type), ' ', field('Joueur', player), ' ', field('Durée', duration), ' ',
    field('Motif', reason), ' ', el('button', { type: 'submit', textContent: 'Appliquer' }));
  form.addEventListener('submit', (e) => {
    e.preventDefault();
    run(async () => {
      const query = new URLSearchParams({ player: player.value, duration: duration.value, reason: reason.value });
      await call('POST', `${type.value}?${query}`);
      form.reset();
    });
  });
  const onlyActive = el('input', { type: 'checkbox', checked: true });
  onlyActive.addEventListener('change', () => run(async () => {}));

  function state(s) {
    if (s.revokedAt) return `levée par ${s.revokedBy} le ${date(s.revokedAt)}`;
    if (!s.expiresAt) return 'définitive';
    return active(s) ? `jusqu'au ${date(s.expiresAt)}` : 'terminée';
  }

  async function refresh() {
    const list = await call('GET', `sanctions?active=${onlyActive.checked}`);
    if (!alive) return;
    if (!list.length) {
      content.textContent = 'Aucune sanction.';
      return;
    }
    const table = el('table');
    table.createTHead().insertRow().append(...['Joueur', 'Type', 'Motif', 'Par', 'Le', 'État', ''].map((t) => el('th', { textContent: t })));
    const rows = table.createTBody();
    for (const s of list) {
      const actions = el('td');
      if (active(s)) {
        const lift = el('button', { type: 'button', textContent: 'Lever' });
        lift.setAttribute('aria-label', `Lever le ${kind(s).toLowerCase()} de ${s.player || s.uuid}`);
        lift.addEventListener('click', () => run(() => call('DELETE', `${s.type === 'BAN' ? 'bans' : 'mutes'}/${encodeURIComponent(s.uuid)}`)));
        actions.append(lift);
      }
      rows.insertRow().append(...[s.player || s.uuid, kind(s), s.reason || '', s.issuer, date(s.createdAt), state(s)]
        .map((t) => el('td', { textContent: t })), actions);
    }
    content.replaceChildren(table);
  }

  root.replaceChildren(el('h1', { textContent: 'Sanctions' }), error, form, field('Seulement les sanctions en cours', onlyActive), content);
  run(async () => {});
  return () => { alive = false; };
}

// Page « Sanctions » du dashboard : signalements à traiter, historique, ajout et levée des sanctions.
export function mount(root, api) {
  /** Texte dans la langue du dashboard (français si elle n'est pas transmise). */
  const tr = (fr, en) => (api.lang === 'en' ? en : fr);
  let alive = true;
  const el = (tag, props = {}, ...children) => {
    const e = Object.assign(document.createElement(tag), props);
    e.append(...children);
    return e;
  };
  const date = (ms) => new Date(ms).toLocaleString();
  const KINDS = { BAN: [tr('Bannissement', 'Ban'), 'bans'], MUTE: ['Mute', 'mutes'], WARN: [tr('Avertissement', 'Warning'), 'warnings'] };
  const kind = (s) => KINDS[s.type][0];
  const active = (s) => !s.revokedAt && (!s.expiresAt || s.expiresAt > Date.now());
  const error = el('p', { className: 'error', hidden: true });
  error.setAttribute('role', 'alert');
  const content = el('div', { className: 'card' });
  const reports = el('div', { className: 'card' });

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
  const type = el('select', {}, el('option', { value: 'bans', textContent: tr('Bannir', 'Ban') }), el('option', { value: 'mutes', textContent: tr('Rendre muet', 'Mute') }),
    el('option', { value: 'warnings', textContent: tr('Avertir', 'Warn') }));
  const player = el('input', { required: true, placeholder: tr('nom ou UUID', 'name or UUID') });
  const duration = el('input', { placeholder: 'perm', size: 8, title: tr('30m, 12h, 7d, 2w ; vide : définitif', '30m, 12h, 7d, 2w; empty: permanent') });
  const reason = el('input', { maxLength: 300 });
  type.addEventListener('change', () => {
    duration.disabled = type.value === 'warnings';
    reason.required = type.value === 'warnings';
  });
  const form = el('form', { className: 'card' }, field('Action', type), ' ', field(tr('Joueur', 'Player'), player), ' ', field(tr('Durée', 'Duration'), duration), ' ',
    field(tr('Motif', 'Reason'), reason), ' ', el('button', { type: 'submit', textContent: tr('Appliquer', 'Apply') }));
  form.addEventListener('submit', (e) => {
    e.preventDefault();
    run(async () => {
      const query = new URLSearchParams({ player: player.value, duration: duration.value, reason: reason.value });
      await call('POST', `${type.value}?${query}`);
      form.reset();
      type.dispatchEvent(new Event('change'));
    });
  });
  const onlyActive = el('input', { type: 'checkbox', checked: true });
  onlyActive.addEventListener('change', () => run(async () => {}));

  function state(s) {
    if (s.revokedAt) return tr(`levée par ${s.revokedBy} le ${date(s.revokedAt)}`, `lifted by ${s.revokedBy} on ${date(s.revokedAt)}`);
    if (!s.expiresAt) return tr('définitive', 'permanent');
    return active(s) ? tr(`jusqu'au ${date(s.expiresAt)}`, `until ${date(s.expiresAt)}`) : tr('terminée', 'expired');
  }

  async function refreshReports() {
    const list = await call('GET', 'reports');
    if (!alive) return;
    if (!list.length) {
      reports.textContent = tr('Aucun signalement à traiter.', 'No open reports.');
      return;
    }
    const table = el('table');
    table.createTHead().insertRow().append(...[tr('Joueur', 'Player'), tr('Motif', 'Reason'), tr('Serveur', 'Server'), tr('Signalé par', 'Reported by'), tr('Le', 'Date'), ''].map((t) => el('th', { textContent: t })));
    const rows = table.createTBody();
    for (const r of list) {
      const done = el('button', { type: 'button', textContent: tr('Traité', 'Done') });
      done.setAttribute('aria-label', tr(`Marquer comme traité le signalement de ${r.player}`, `Mark the report about ${r.player} as done`));
      done.addEventListener('click', () => run(() => call('DELETE', `reports/${encodeURIComponent(r.id)}`)));
      rows.insertRow().append(...[r.player, r.reason, r.server || '', r.reporter, date(r.createdAt)].map((t) => el('td', { textContent: t })),
        el('td', {}, done));
    }
    reports.replaceChildren(table);
  }

  async function refresh() {
    await refreshReports();
    const list = await call('GET', `sanctions?active=${onlyActive.checked}`);
    if (!alive) return;
    if (!list.length) {
      content.textContent = tr('Aucune sanction.', 'No sanctions.');
      return;
    }
    const table = el('table');
    table.createTHead().insertRow().append(...[tr('Joueur', 'Player'), 'Type', tr('Motif', 'Reason'), tr('Par', 'By'), tr('Le', 'Date'), tr('État', 'State'), ''].map((t) => el('th', { textContent: t })));
    const rows = table.createTBody();
    for (const s of list) {
      const actions = el('td');
      if (active(s)) {
        const lift = el('button', { type: 'button', textContent: tr('Lever', 'Lift') });
        lift.setAttribute('aria-label', tr(`Lever le ${kind(s).toLowerCase()} de ${s.player || s.uuid}`, `Lift the ${kind(s).toLowerCase()} of ${s.player || s.uuid}`));
        lift.addEventListener('click', () => run(() => call('DELETE', `${KINDS[s.type][1]}/${encodeURIComponent(s.uuid)}`)));
        actions.append(lift);
      }
      rows.insertRow().append(...[s.player || s.uuid, kind(s), s.reason || '', s.issuer, date(s.createdAt), state(s)]
        .map((t) => el('td', { textContent: t })), actions);
    }
    content.replaceChildren(table);
  }

  root.replaceChildren(el('h1', { textContent: 'Sanctions' }), error, el('h2', { textContent: tr('Signalements', 'Reports') }), reports,
    el('h2', { textContent: tr('Sanctions des joueurs', 'Player sanctions') }), form, field(tr('Seulement les sanctions en cours', 'Active sanctions only'), onlyActive), content);
  run(async () => {});
  return () => { alive = false; };
}

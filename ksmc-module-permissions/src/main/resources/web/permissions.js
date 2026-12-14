// Page « Permissions » du dashboard. Tout texte passe par textContent : un préfixe ne peut pas injecter de HTML.
const enc = encodeURIComponent;

function h(tag, props = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k in el) el[k] = v;
    else el.setAttribute(k, v);
  }
  el.append(...children.filter((c) => c !== null && c !== undefined));
  return el;
}

const until = (ms) => (ms ? ` (jusqu'au ${new Date(ms).toLocaleString()})` : '');

export function mount(root, api) {
  const error = h('p', { className: 'error', role: 'alert', hidden: true });
  const groupsBox = h('div', { className: 'card' });
  const playerBox = h('div', { className: 'card' });
  let alive = true;
  let player = '';

  async function call(method, path, query = {}) {
    const q = Object.entries(query).filter(([, v]) => v !== '' && v !== undefined).map(([k, v]) => `${k}=${enc(v)}`).join('&');
    const r = await api.fetch(path + (q ? `?${q}` : ''), { method });
    const body = r.status === 204 ? null : await r.json().catch(() => null);
    if (!r.ok) throw new Error((body && body.error) || `HTTP ${r.status}`);
    return body;
  }

  /** Exécute puis recharge ; l'erreur s'affiche en haut de la page. */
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

  const button = (label, action, title) =>
    h('button', { type: 'button', title: title || label, 'aria-label': title || label, onclick: () => run(action) }, label);

  /** Petit formulaire en ligne : champs [nom, libellé, obligatoire?] puis un bouton. */
  function form(label, fields, submit) {
    const inputs = fields.map(([name, text, required]) =>
      h('input', { name, placeholder: text, 'aria-label': text, required: !!required }));
    return h('form', {
      className: 'row',
      onsubmit: (e) => {
        e.preventDefault();
        run(() => submit(Object.fromEntries(inputs.map((i) => [i.name, i.value.trim()]))));
      },
    }, ...inputs, h('button', { type: 'submit' }, label));
  }

  const PERMISSION = [['permission', 'Permission (ex. essentials.*)', true], ['duration', 'Durée (ex. 30d)'], ['task', 'Task']];

  function entries(list, path) {
    const rows = list.map((p) => h('li', { className: 'row' },
      h('code', {}, `${p.value ? '' : 'refusé : '}${p.permission}`),
      h('span', { className: 'muted' }, `${p.task ? `task ${p.task}` : ''}${until(p.expiresAt)}`),
      button('×', () => call('DELETE', path, { permission: p.permission, task: p.task || '' }), `Retirer ${p.permission}`)));
    return h('div', {}, h('ul', {}, ...rows),
      form('Accorder', PERMISSION, (v) => call('POST', path, v)),
      form('Refuser', PERMISSION, (v) => call('POST', path, { ...v, value: 'false' })));
  }

  function groupView(g) {
    const path = `groups/${enc(g.name)}`;
    return h('details', { 'data-group': g.name, open: opened.has(g.name), ontoggle: (e) => opened[e.target.open ? 'add' : 'delete'](g.name) },
      h('summary', {}, h('strong', {}, g.name), ` priorité ${g.priority}${g.isDefault ? ' · par défaut' : ''}`,
        h('span', { className: 'muted' }, g.prefix ? ` préfixe « ${g.prefix} »` : '')),
      entries(g.permissions, `${path}/permissions`),
      h('div', { className: 'row' }, h('span', {}, 'Hérite de :'),
        ...g.inherits.map((p) => button(`${p} ×`, () => call('DELETE', `${path}/parents/${enc(p)}`), `Ne plus hériter de ${p}`)),
        form('Ajouter', [['parent', 'Groupe', true]], (v) => call('POST', `${path}/parents/${enc(v.parent)}`))),
      form('Modifier', [['priority', 'Priorité'], ['prefix', 'Préfixe'], ['suffix', 'Suffixe'], ['default', 'Par défaut (true/false)']],
        (v) => call('PUT', path, v)),
      button('Supprimer le groupe', async () => {
        if (confirm(`Supprimer le groupe ${g.name} ? Ses membres perdront ses permissions.`)) await call('DELETE', path);
      }));
  }

  const opened = new Set();

  async function refresh() {
    const groups = await call('GET', 'groups');
    const p = player ? await call('GET', `players/${enc(player)}`) : null;
    if (!alive) return;
    groupsBox.replaceChildren(h('h2', {}, 'Groupes'), ...groups.map(groupView),
      form('Créer un groupe', [['group', 'Nom', true], ['priority', 'Priorité'], ['prefix', 'Préfixe']],
        ({ group, ...v }) => call('PUT', `groups/${enc(group)}`, v)));
    const search = form('Afficher', [['player', 'Nom ou UUID', true]], (v) => { player = v.player; });
    playerBox.replaceChildren(h('h2', {}, 'Joueur'), search);
    if (!p) return;
    const path = `players/${enc(p.uuid)}`;
    playerBox.append(h('h3', {}, p.name || p.uuid),
      h('div', { className: 'row' }, h('span', {}, 'Groupes :'),
        ...p.groups.map((m) => button(`${m.group}${until(m.expiresAt)} ×`, () => call('DELETE', `${path}/groups/${enc(m.group)}`),
          `Retirer du groupe ${m.group}`))),
      form('Ajouter au groupe', [['group', 'Groupe', true], ['duration', 'Durée (ex. 30d)']],
        ({ group, duration }) => call('POST', `${path}/groups/${enc(group)}`, { duration })),
      entries(p.permissions, `${path}/permissions`));
  }

  root.replaceChildren(h('h1', {}, 'Permissions'), error, groupsBox, playerBox);
  run(async () => {});
  return () => { alive = false; };
}

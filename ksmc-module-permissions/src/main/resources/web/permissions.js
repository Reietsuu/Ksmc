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

export function mount(root, api) {
  /** Texte dans la langue du dashboard (français si elle n'est pas transmise). */
  const tr = (fr, en) => (api.lang === 'en' ? en : fr);
  const error = h('p', { className: 'error', role: 'alert', hidden: true });
  const groupsBox = h('div', { className: 'card' });
  const playerBox = h('div', { className: 'card' });
  const until = (ms) => (ms ? ` (${tr('jusqu\'au', 'until')} ${new Date(ms).toLocaleString()})` : '');
  let alive = true;
  let player = '';

  async function call(method, path, query = {}, content = undefined) {
    const q = Object.entries(query).filter(([, v]) => v !== '' && v !== undefined).map(([k, v]) => `${k}=${enc(v)}`).join('&');
    const r = await api.fetch(path + (q ? `?${q}` : ''), { method, ...(content === undefined ? {} : { body: content }) });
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

  const PERMISSION = [['permission', tr('Permission (ex. essentials.*)', 'Permission (e.g. essentials.*)'), true],
    ['duration', tr('Durée (ex. 30d)', 'Duration (e.g. 30d)')], ['task', 'Task']];

  function entries(list, path) {
    const rows = list.map((p) => h('li', { className: 'row' },
      h('code', {}, `${p.value ? '' : tr('refusé : ', 'denied: ')}${p.permission}`),
      h('span', { className: 'muted' }, `${p.task ? `task ${p.task}` : ''}${until(p.expiresAt)}`),
      button('×', () => call('DELETE', path, { permission: p.permission, task: p.task || '' }), `${tr('Retirer', 'Remove')} ${p.permission}`)));
    return h('div', {}, h('ul', {}, ...rows),
      form(tr('Accorder', 'Grant'), PERMISSION, (v) => call('POST', path, v)),
      form(tr('Refuser', 'Deny'), PERMISSION, (v) => call('POST', path, { ...v, value: 'false' })));
  }

  function groupView(g) {
    const path = `groups/${enc(g.name)}`;
    return h('details', { 'data-group': g.name, open: opened.has(g.name), ontoggle: (e) => opened[e.target.open ? 'add' : 'delete'](g.name) },
      h('summary', {}, h('strong', {}, g.name), ` ${tr('priorité', 'priority')} ${g.priority}${g.isDefault ? tr(' · par défaut', ' · default') : ''}`,
        h('span', { className: 'muted' }, g.prefix ? tr(` préfixe « ${g.prefix} »`, ` prefix “${g.prefix}”`) : '')),
      entries(g.permissions, `${path}/permissions`),
      h('div', { className: 'row' }, h('span', {}, tr('Hérite de :', 'Inherits from:')),
        ...g.inherits.map((p) => button(`${p} ×`, () => call('DELETE', `${path}/parents/${enc(p)}`), `${tr('Ne plus hériter de', 'Stop inheriting from')} ${p}`)),
        form(tr('Ajouter', 'Add'), [['parent', tr('Groupe', 'Group'), true]], (v) => call('POST', `${path}/parents/${enc(v.parent)}`))),
      form(tr('Modifier', 'Update'), [['priority', tr('Priorité', 'Priority')], ['prefix', tr('Préfixe', 'Prefix')], ['suffix', tr('Suffixe', 'Suffix')],
        ['default', tr('Par défaut (true/false)', 'Default (true/false)')]],
        (v) => call('PUT', path, v)),
      button(tr('Supprimer le groupe', 'Delete group'), async () => {
        if (confirm(tr(`Supprimer le groupe ${g.name} ? Ses membres perdront ses permissions.`,
          `Delete group ${g.name}? Its members will lose its permissions.`))) await call('DELETE', path);
      }));
  }

  const opened = new Set();

  /** Contenu d'un fichier, décompressé s'il est en gzip. */
  async function textOf(file) {
    const start = new Uint8Array(await file.slice(0, 2).arrayBuffer());
    if (start[0] !== 0x1f || start[1] !== 0x8b) return file.text();
    return new Response(file.stream().pipeThrough(new DecompressionStream('gzip'))).text();
  }

  /** Import : compte rendu d'abord, écriture seulement après confirmation. */
  function importView(path, label, summary, help) {
    const report = h('div', { role: 'status' });
    const show = (r, ...actions) => report.replaceChildren(
      h('p', {}, `${r.preview ? tr('À importer :', 'To import:') : tr('Importé :', 'Imported:')} ${r.groups} ${tr('groupe(s)', 'group(s)')}, ${r.players} ${tr('joueur(s)', 'player(s)')}, ${r.permissions} permission(s).`),
      h('ul', {}, ...r.ignored.map((i) => h('li', {}, `${tr('Ignoré', 'Ignored')}, ${i.reason} : ${i.count} (${i.examples.join(', ')}${i.count > i.examples.length ? '…' : ''})`)),
        ...r.warnings.map((w) => h('li', {}, `${tr('À vérifier :', 'To check:')} ${w}`))), ...actions);
    const input = h('input', { type: 'file', accept: '.json,.gz', 'aria-label': label, onchange: () => run(async () => {
      report.replaceChildren();
      if (!input.files[0]) return;
      const content = await textOf(input.files[0]);
      const preview = await call('POST', path, { preview: 'true' }, content);
      show(preview, button(tr('Importer', 'Import'), async () => { show(await call('POST', path, {}, content)); input.value = ''; }));
    }) });
    return h('details', { className: 'card' }, h('summary', {}, summary),
      h('p', { className: 'muted' }, `${help} ${tr('Rien n\'est supprimé ; un compte rendu s\'affiche avant l\'import.',
        'Nothing is deleted; a summary is shown before the import.')}`),
      input, report);
  }

  async function refresh() {
    const groups = await call('GET', 'groups');
    const p = player ? await call('GET', `players/${enc(player)}`) : null;
    if (!alive) return;
    groupsBox.replaceChildren(h('h2', {}, tr('Groupes', 'Groups')), ...groups.map(groupView),
      form(tr('Créer un groupe', 'Create a group'), [['group', tr('Nom', 'Name'), true], ['priority', tr('Priorité', 'Priority')], ['prefix', tr('Préfixe', 'Prefix')]],
        ({ group, ...v }) => call('PUT', `groups/${enc(group)}`, v)));
    const search = form(tr('Afficher', 'Show'), [['player', tr('Nom ou UUID', 'Name or UUID'), true]], (v) => { player = v.player; });
    playerBox.replaceChildren(h('h2', {}, tr('Joueur', 'Player')), search);
    if (!p) return;
    const path = `players/${enc(p.uuid)}`;
    playerBox.append(h('h3', {}, p.name || p.uuid),
      h('div', { className: 'row' }, h('span', {}, tr('Groupes :', 'Groups:')),
        ...p.groups.map((m) => button(`${m.group}${until(m.expiresAt)} ×`, () => call('DELETE', `${path}/groups/${enc(m.group)}`),
          `${tr('Retirer du groupe', 'Remove from group')} ${m.group}`))),
      form(tr('Ajouter au groupe', 'Add to group'), [['group', tr('Groupe', 'Group'), true], ['duration', tr('Durée (ex. 30d)', 'Duration (e.g. 30d)')]],
        ({ group, duration }) => call('POST', `${path}/groups/${enc(group)}`, { duration })),
      entries(p.permissions, `${path}/permissions`));
  }

  root.replaceChildren(h('h1', {}, 'Permissions'), error, groupsBox, playerBox,
    importView('import/luckperms', tr('Fichier LuckPerms', 'LuckPerms file'), tr('Importer depuis LuckPerms', 'Import from LuckPerms'),
      tr('Fichier créé par la commande /lp export.', 'File created by the /lp export command.')),
    importView('import/cloudperms', tr('Fichier CloudNet', 'CloudNet file'), tr('Importer depuis CloudNet (CloudPerms)', 'Import from CloudNet (CloudPerms)'),
      tr('permissions.json d\'abord (groupes), puis l\'export JSON de la table cloudnet_permission_users (joueurs).',
        'permissions.json first (groups), then the JSON export of the cloudnet_permission_users table (players).')));
  run(async () => {});
  return () => { alive = false; };
}

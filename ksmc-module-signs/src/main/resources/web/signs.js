// Page « Panneaux » du dashboard : liste et suppression. La création se fait en jeu, devant le panneau.
export function mount(root, api) {
  /** Texte dans la langue du dashboard (français si elle n'est pas transmise). */
  const tr = (fr, en) => (api.lang === 'en' ? en : fr);
  let alive = true;
  const cell = (text) => {
    const td = document.createElement('td');
    td.textContent = text;
    return td;
  };
  const error = document.createElement('p');
  error.className = 'error';
  error.hidden = true;
  error.setAttribute('role', 'alert');
  const content = document.createElement('div');
  content.className = 'card';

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
    const body = r.status === 204 ? null : await r.json().catch(() => null);
    if (!r.ok) throw new Error((body && body.error) || `HTTP ${r.status}`);
    return body;
  }

  const npcs = document.createElement('div');
  npcs.className = 'card';

  function showNpcs(list) {
    if (!list.length) {
      npcs.textContent = tr('Aucun PNJ. En jeu, place-toi au bon endroit et lance /cloudnpc create <task>.',
        'No NPCs. In game, stand where it should be and run /cloudnpc create <task>.');
      return;
    }
    const table = document.createElement('table');
    const head = table.createTHead().insertRow();
    for (const title of [tr('Dans', 'In'), tr('Envoie vers', 'Sends to'), 'Type', tr('Monde', 'World'), 'Position', '']) {
      const th = document.createElement('th');
      th.textContent = title;
      head.append(th);
    }
    const rows = table.createTBody();
    for (const n of list) {
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.textContent = tr('Supprimer', 'Delete');
      remove.setAttribute('aria-label', tr(`Supprimer le PNJ ${n.target} en ${n.x} ${n.y} ${n.z}`, `Delete NPC ${n.target} at ${n.x} ${n.y} ${n.z}`));
      remove.addEventListener('click', () => run(() => call('DELETE', `npcs/${encodeURIComponent(n.id)}`)));
      const actions = document.createElement('td');
      actions.append(remove);
      rows.insertRow().append(cell(n.task), cell(n.target), cell(n.skin ? `${n.type} (${n.skin})` : n.type), cell(n.world), cell(`${n.x} ${n.y} ${n.z}`), actions);
    }
    npcs.replaceChildren(table);
  }

  async function refresh() {
    const signs = await call('GET', 'signs');
    const list = await call('GET', 'npcs');
    if (!alive) return;
    showNpcs(list);
    if (!signs.length) {
      content.textContent = tr('Aucun panneau. En jeu, regarde un panneau du lobby et lance /cloudsign create <task>.',
        'No signs. In game, look at a sign in the lobby and run /cloudsign create <task>.');
      return;
    }
    const table = document.createElement('table');
    const head = table.createTHead().insertRow();
    for (const title of [tr('Dans', 'In'), tr('Affiche', 'Shows'), tr('Monde', 'World'), 'Position', '']) {
      const th = document.createElement('th');
      th.textContent = title;
      head.append(th);
    }
    const rows = table.createTBody();
    for (const s of signs) {
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.textContent = tr('Supprimer', 'Delete');
      remove.setAttribute('aria-label', tr(`Supprimer le panneau ${s.target} en ${s.x} ${s.y} ${s.z}`, `Delete sign ${s.target} at ${s.x} ${s.y} ${s.z}`));
      remove.addEventListener('click', () => run(() => call('DELETE', `signs/${encodeURIComponent(s.id)}`)));
      const actions = document.createElement('td');
      actions.append(remove);
      rows.insertRow().append(cell(s.task), cell(s.target), cell(s.world), cell(`${s.x} ${s.y} ${s.z}`), actions);
    }
    content.replaceChildren(table);
  }

  const title = document.createElement('h1');
  title.textContent = tr('Panneaux de connexion', 'Join signs');
  const npcTitle = document.createElement('h2');
  npcTitle.textContent = tr('PNJ', 'NPCs');
  root.replaceChildren(title, error, content, npcTitle, npcs);
  run(async () => {});
  return () => { alive = false; };
}

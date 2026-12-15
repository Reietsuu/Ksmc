// Page « Panneaux » du dashboard : liste et suppression. La création se fait en jeu, devant le panneau.
export function mount(root, api) {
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

  async function refresh() {
    const signs = await call('GET', 'signs');
    if (!alive) return;
    if (!signs.length) {
      content.textContent = 'Aucun panneau. En jeu, regarde un panneau du lobby et lance /cloudsign create <task>.';
      return;
    }
    const table = document.createElement('table');
    const head = table.createTHead().insertRow();
    for (const title of ['Dans', 'Affiche', 'Monde', 'Position', '']) {
      const th = document.createElement('th');
      th.textContent = title;
      head.append(th);
    }
    const rows = table.createTBody();
    for (const s of signs) {
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.textContent = 'Supprimer';
      remove.setAttribute('aria-label', `Supprimer le panneau ${s.target} en ${s.x} ${s.y} ${s.z}`);
      remove.addEventListener('click', () => run(() => call('DELETE', `signs/${encodeURIComponent(s.id)}`)));
      const actions = document.createElement('td');
      actions.append(remove);
      rows.insertRow().append(cell(s.task), cell(s.target), cell(s.world), cell(`${s.x} ${s.y} ${s.z}`), actions);
    }
    content.replaceChildren(table);
  }

  const title = document.createElement('h1');
  title.textContent = 'Panneaux de connexion';
  root.replaceChildren(title, error, content);
  run(async () => {});
  return () => { alive = false; };
}

// Page « File d'attente » du dashboard : qui attend, pour quelle task et depuis quand.
export function mount(root, api) {
  /** Texte dans la langue du dashboard (français si elle n'est pas transmise). */
  const tr = (fr, en) => (api.lang === 'en' ? en : fr);
  const el = (tag, props = {}, ...children) => {
    const e = Object.assign(document.createElement(tag), props);
    e.append(...children);
    return e;
  };
  const error = el('p', { className: 'error', hidden: true });
  error.setAttribute('role', 'alert');
  const content = el('div', { className: 'card' });
  const wait = (s) => (s < 60 ? `${s} s` : `${Math.floor(s / 60)} min ${s % 60} s`);

  async function refresh() {
    try {
      const r = await api.fetch('queues');
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const list = await r.json();
      error.hidden = true;
      if (!list.length) {
        content.textContent = tr('Personne n’attend.', 'Nobody is waiting.');
        return;
      }
      const table = el('table');
      table.createTHead().insertRow().append(...['Task', 'Position', tr('Joueur', 'Player'), tr('Places', 'Seats'), tr('Attente', 'Waiting')].map((t) => el('th', { textContent: t })));
      const rows = table.createTBody();
      for (const p of list) {
        rows.insertRow().append(...[p.task, p.position, p.player + (p.priority ? tr(' (prioritaire)', ' (priority)') : ''), p.size, wait(p.waitingSeconds)]
          .map((t) => el('td', { textContent: t })));
      }
      content.replaceChildren(table);
    } catch (e) {
      error.textContent = e.message;
      error.hidden = false;
    }
  }

  root.replaceChildren(el('h1', { textContent: tr('File d’attente', 'Queue') }), error, content);
  refresh();
  const timer = setInterval(refresh, 5000);
  return () => clearInterval(timer);
}

import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
// @ts-expect-error le dashboard n'embarque pas les types de Node
import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';

// Page livrée par le module intégré « signs » (hors du bundle du dashboard).
const here = import.meta.url; // variable à part : Vite réécrirait new URL('...', import.meta.url) en adresse d'asset
const source = readFileSync(new URL('../../../ksmc-module-signs/src/main/resources/web/signs.js', here).pathname);

it('liste les panneaux et les PNJ, et en supprime', async () => {
  let signs = [{ id: 'abc', task: 'lobby', target: 'bedwars', world: '<b>world</b>', x: 1, y: 64, z: -3 }];
  let npcs = [{ id: 'n1', task: 'lobby', target: 'arcade', type: 'VILLAGER', world: 'hub', x: 2.5, y: 64, z: 0.5 }];
  const api = {
    fetch: async (path: string, init?: RequestInit) => {
      if (init?.method === 'DELETE' && path === 'signs/abc') {
        signs = [];
        return new Response(null, { status: 204 });
      }
      if (init?.method === 'DELETE' && path === 'npcs/n1') {
        npcs = [];
        return new Response(null, { status: 204 });
      }
      return Response.json(path === 'npcs' ? npcs : signs);
    },
  };
  const { mount } = await import(/* @vite-ignore */ `data:text/javascript;base64,${source.toString('base64')}`);
  document.body.replaceChildren(document.createElement('div'));
  mount(document.body.firstElementChild, api);
  expect(await screen.findByText('<b>world</b>')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Supprimer le panneau bedwars en 1 64 -3' }));
  await waitFor(() => expect(screen.getByText(/Aucun panneau/)).toBeInTheDocument());
  await userEvent.click(screen.getByRole('button', { name: 'Supprimer le PNJ arcade en 2.5 64 0.5' }));
  await waitFor(() => expect(screen.getByText(/Aucun PNJ/)).toBeInTheDocument());
});

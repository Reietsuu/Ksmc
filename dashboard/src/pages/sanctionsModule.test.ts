import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
// @ts-expect-error le dashboard n'embarque pas les types de Node
import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';

// Page livrée par le module intégré « sanctions » (hors du bundle du dashboard).
const here = import.meta.url; // variable à part : Vite réécrirait new URL('...', import.meta.url) en adresse d'asset
const source = readFileSync(new URL('../../../ksmc-module-sanctions/src/main/resources/web/sanctions.js', here).pathname);

it('bannit un joueur, puis lève la sanction', async () => {
  const calls: string[] = [];
  let list: object[] = [];
  let reports = [{ id: 'r1', player: 'Eve', reason: '<b>vol</b>', server: 'lobby-1', reporter: 'Cid', createdAt: 1 }];
  const api = {
    fetch: async (path: string, init?: RequestInit) => {
      calls.push(`${init?.method} ${path}`);
      if (path.startsWith('reports')) {
        if (init?.method === 'DELETE') reports = [];
        return Response.json(reports);
      }
      if (init?.method === 'POST') {
        list = [{ id: 'a', type: 'BAN', uuid: 'u1', player: '<i>Bob</i>', reason: 'triche', issuer: 'admin', createdAt: 1, expiresAt: 0 }];
        return Response.json(list[0]);
      }
      if (init?.method === 'DELETE') list = [];
      return Response.json(list);
    },
  };
  const { mount } = await import(/* @vite-ignore */ `data:text/javascript;base64,${source.toString('base64')}`);
  document.body.replaceChildren(document.createElement('div'));
  mount(document.body.firstElementChild, api);
  await screen.findByText('Aucune sanction.');
  await userEvent.type(screen.getByLabelText('Joueur'), 'Bob');
  await userEvent.type(screen.getByLabelText('Durée'), '7d');
  await userEvent.type(screen.getByLabelText('Motif'), 'triche & insultes');
  await userEvent.click(screen.getByRole('button', { name: 'Appliquer' }));
  expect(await screen.findByText('<i>Bob</i>')).toBeInTheDocument();
  expect(calls).toContain('POST bans?player=Bob&duration=7d&reason=triche+%26+insultes');
  await userEvent.click(screen.getByRole('button', { name: 'Lever le bannissement de <i>Bob</i>' }));
  await waitFor(() => expect(screen.getByText('Aucune sanction.')).toBeInTheDocument());
  expect(calls).toContain('DELETE bans/u1');
  await userEvent.selectOptions(screen.getByLabelText('Action'), 'Avertir');
  expect(screen.getByLabelText('Durée')).toBeDisabled();
  expect(screen.getByText('<b>vol</b>')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Marquer comme traité le signalement de Eve' }));
  await waitFor(() => expect(screen.getByText('Aucun signalement à traiter.')).toBeInTheDocument());
  expect(calls).toContain('DELETE reports/r1');
});

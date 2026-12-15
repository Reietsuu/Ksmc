import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
// @ts-expect-error le dashboard n'embarque pas les types de Node
import { readFileSync } from 'node:fs';
// @ts-expect-error idem ; jsdom ne sait pas lire le contenu d'un File
import { Blob as NodeBlob } from 'node:buffer';
// @ts-expect-error idem
import { gzipSync } from 'node:zlib';
import { describe, expect, it } from 'vitest';

// Page livrée par le module intégré « permissions » (hors du bundle du dashboard).
const here = import.meta.url; // variable à part : Vite réécrirait new URL('...', import.meta.url) en adresse d'asset
const source = readFileSync(new URL('../../../ksmc-module-permissions/src/main/resources/web/permissions.js', here).pathname);
const url = `data:text/javascript;base64,${source.toString('base64')}`;

const group = { name: 'modo', priority: 50, prefix: '<img src=x onerror=alert(1)>', isDefault: false, inherits: ['joueur'],
  permissions: [{ permission: 'essentials.*', value: true, expiresAt: 0 }, { permission: 'essentials.ban', value: false, task: 'lobby', expiresAt: 0 }] };
const alice = { uuid: 'u-1', name: 'Alice', groups: [{ group: 'modo', expiresAt: 0 }], permissions: [] };

async function open(answer: (method: string, path: string) => Response | undefined = () => undefined) {
  const calls: string[] = [];
  const bodies: unknown[] = [];
  const api = {
    fetch: async (path: string, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      calls.push(`${method} ${path}`);
      if (init?.body !== undefined) bodies.push(init.body);
      const custom = answer(method, path);
      if (custom) return custom;
      if (method === 'DELETE') return new Response(null, { status: 204 });
      return Response.json(path === 'groups' ? [group] : path.startsWith('players/') ? alice : group);
    },
  };
  const { mount } = await import(/* @vite-ignore */ url);
  const root = document.createElement('div');
  document.body.replaceChildren(root);
  mount(root, api);
  await screen.findByText('modo');
  return { calls, bodies, root };
}

describe('page du module permissions', () => {
  it('affiche les groupes sans interpréter leur contenu', async () => {
    const { root } = await open();
    expect(screen.getByText('refusé : essentials.ban')).toBeInTheDocument();
    expect(root.querySelector('img')).toBeNull();
  });

  it('accorde, refuse et retire une permission', async () => {
    const { calls, root } = await open();
    const box = () => within(root.querySelector('[data-group=modo]') as HTMLElement);
    const form = (label: string) => within(box().getByRole('button', { name: label, hidden: true }).closest('form')!);
    await userEvent.type(form('Accorder').getByLabelText(/Permission/), 'fly.*');
    await userEvent.type(form('Accorder').getByLabelText(/Durée/), '30d');
    await userEvent.click(form('Accorder').getByRole('button', { hidden: true }));
    await waitFor(() => expect(calls).toContain('POST groups/modo/permissions?permission=fly.*&duration=30d'));
    await userEvent.type(form('Refuser').getByLabelText(/Permission/), 'op');
    await userEvent.click(form('Refuser').getByRole('button', { hidden: true }));
    await waitFor(() => expect(calls).toContain('POST groups/modo/permissions?permission=op&value=false'));
    await userEvent.click(box().getByRole('button', { name: 'Retirer essentials.ban', hidden: true }));
    await waitFor(() => expect(calls).toContain('DELETE groups/modo/permissions?permission=essentials.ban&task=lobby'));
  });

  it('importe un export LuckPerms après un compte rendu', async () => {
    const report = { groups: 2, players: 3, permissions: 4, warnings: [],
      ignored: [{ reason: 'limité par « world »', count: 1, examples: ['groupe vip : fly'] }] };
    const { calls, bodies } = await open((_, path) =>
      path.startsWith('import/') ? Response.json({ ...report, preview: path.includes('preview') }) : undefined);
    const input = screen.getByLabelText('Fichier LuckPerms');
    Object.defineProperty(input, 'files', { value: [new NodeBlob([gzipSync('{"groups":{}}')])] });
    fireEvent.change(input);
    await screen.findByText(/À importer : 2 groupe/);
    expect(screen.getByText(/limité par « world »/)).toBeInTheDocument();
    expect(calls).not.toContain('POST import/luckperms');
    await userEvent.click(screen.getByRole('button', { name: 'Importer', hidden: true }));
    await screen.findByText(/Importé : 2 groupe/);
    expect(calls).toContain('POST import/luckperms');
    expect(bodies).toEqual(['{"groups":{}}', '{"groups":{}}']);
  });

  it('ajoute un joueur à un groupe et affiche les erreurs', async () => {
    const { calls } = await open((method, path) =>
      method === 'POST' && path.includes('/groups/inconnu') ? Response.json({ error: 'groupe inconnu : inconnu' }, { status: 404 }) : undefined);
    await userEvent.type(screen.getByLabelText('Nom ou UUID'), 'Alice{Enter}');
    expect(await screen.findByRole('heading', { name: 'Alice' })).toBeInTheDocument();
    const form = within(screen.getByRole('button', { name: 'Ajouter au groupe' }).closest('form')!);
    await userEvent.type(form.getByLabelText('Groupe'), 'inconnu{Enter}');
    expect(await screen.findByText('groupe inconnu : inconnu')).toBeVisible();
    expect(calls).toContain('POST players/u-1/groups/inconnu');
  });
});

import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { me, mockApi, renderApp } from '../test/utils';
import { Backups } from './Backups';

const BASE = '/api/v1/services/survie-1/backups';

function render(perms: string[], offsite: { offsite?: boolean }[] = [{}, {}]) {
  const mock = mockApi({
    'GET /api/v1/auth/me': me(perms),
    [`GET ${BASE}`]: {
      restoring: null,
      backups: [
        { id: '20261214-101500-manual', created: '2026-12-14T10:15:00Z', size: 3 * 1024 * 1024, type: 'manual', ...offsite[0] },
        { id: '20261214-030000', created: '2026-12-14T03:00:00Z', size: 2 * 1024 * 1024, type: 'scheduled', ...offsite[1] },
      ],
    },
    [`POST ${BASE}`]: { id: '20261214-120000-manual' },
    [`POST ${BASE}/20261214-030000/restore`]: {},
  });
  renderApp(<Backups service="survie-1" />);
  return mock;
}

describe('sauvegardes', () => {
  it('lecture seule : liste sans action', async () => {
    render(['ksmc.service.read']);
    expect(await screen.findByText('Planifiée')).toBeInTheDocument();
    expect(screen.getByText('3 Mo')).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
    expect(screen.queryByText('Copie hors du cluster')).toBeNull();
  });

  it('copie hors du cluster affichée seulement si elle est configurée', async () => {
    render(['ksmc.service.read'], [{ offsite: false }, { offsite: true }]);
    expect(await screen.findByText('Copie hors du cluster')).toBeInTheDocument();
    expect(screen.getByText('En attente').closest('tr')).toHaveTextContent('Manuelle');
    expect(screen.getByText('Faite').closest('tr')).toHaveTextContent('Planifiée');
  });

  it('sauvegarde maintenant', async () => {
    const { calls } = render(['*']);
    await userEvent.click(await screen.findByRole('button', { name: 'Sauvegarder maintenant' }));
    expect(await screen.findByRole('status')).toHaveTextContent('20261214-120000-manual');
    expect(calls.some((c) => c.method === 'POST' && c.path === BASE)).toBe(true);
  });

  it('restaure seulement après confirmation', async () => {
    const { calls } = render(['*']);
    const row = (await screen.findByText('Planifiée')).closest('tr')!;
    const restored = () => calls.some((c) => c.path.endsWith('/restore'));
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    await userEvent.click(within(row).getByRole('button', { name: 'Restaurer' }));
    expect(restored()).toBe(false);
    confirm.mockReturnValue(true);
    await userEvent.click(within(row).getByRole('button', { name: 'Restaurer' }));
    await waitFor(() => expect(restored()).toBe(true));
    confirm.mockRestore();
  });
});

import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { me, mockApi, renderApp } from '../test/utils';
import BackupsPage from './BackupsPage';

const BASE = '/api/v1/backups';
const backup = { id: '20261216-040000', created: '2026-12-16T04:00:00Z', size: 2 * 1024 * 1024, type: 'scheduled', offsite: true };

function render(operation: object | null = null) {
  const mock = mockApi({
    'GET /api/v1/auth/me': me(['*']),
    [`GET ${BASE}`]: { operation, backups: [backup] },
    [`POST ${BASE}`]: { id: '20261216-120000-manual' },
    [`POST ${BASE}/20261216-040000/restore`]: {},
  });
  renderApp(<BackupsPage />);
  return mock;
}

describe('sauvegardes du réseau', () => {
  it('liste, crée et restaure après confirmation', async () => {
    const { calls } = render();
    expect(await screen.findByText('Planifiée')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Sauvegarder maintenant' }));
    expect(calls.some((c) => c.method === 'POST' && c.path === BASE)).toBe(true);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    await userEvent.click(screen.getByRole('button', { name: 'Restaurer' }));
    expect(calls.some((c) => c.path.endsWith('/restore'))).toBe(false);
    confirm.mockReturnValue(true);
    await userEvent.click(screen.getByRole('button', { name: 'Restaurer' }));
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('le controller redémarre'));
    confirm.mockRestore();
  });

  it("affiche l'échec de la dernière opération", async () => {
    render({ type: 'backup', id: '20261216-040000', running: false, error: 'disque plein' });
    expect(await screen.findByRole('alert')).toHaveTextContent('disque plein');
  });
});

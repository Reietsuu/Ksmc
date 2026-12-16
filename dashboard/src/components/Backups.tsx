import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toError } from '../api/client';
import { saveBlob } from '../api/templateFiles';
import { P } from '../auth/permissions';
import { useSession } from '../auth/session';
import { ConfirmButton, ErrorBox, formatBytes, Loading } from './ui';

interface Backup {
  id: string;
  created: string;
  size: number;
  type: 'manual' | 'scheduled';
  /** Copiée hors du cluster ; absent si aucune copie n'est configurée. */
  offsite?: boolean;
}

/** Sauvegardes d'un service statique : liste et, avec la permission, sauvegarde, téléchargement, restauration. */
export function Backups({ service }: { service: string }) {
  const { t } = useTranslation();
  const { api, can } = useSession();
  const qc = useQueryClient();
  const [started, setStarted] = useState<string>();
  const base = `/api/v1/services/${encodeURIComponent(service)}/backups`;
  const key = ['backups', service];
  // Les sauvegardes se terminent en arrière-plan : la liste est relue régulièrement.
  const list = useQuery({
    queryKey: key,
    queryFn: () => api.json<{ restoring: string | null; backups: Backup[] }>(base),
    refetchInterval: 10_000,
  });
  const onSuccess = () => qc.invalidateQueries({ queryKey: key });
  const create = useMutation({
    mutationFn: () => api.json<{ id: string }>(base, { method: 'POST' }),
    onSuccess: (r) => {
      setStarted(r.id);
      return onSuccess();
    },
  });
  const restore = useMutation({ mutationFn: (id: string) => api.json(`${base}/${id}/restore`, { method: 'POST' }), onSuccess });
  const remove = useMutation({ mutationFn: (id: string) => api.json(`${base}/${id}`, { method: 'DELETE' }), onSuccess });
  const download = useMutation({
    mutationFn: async (id: string) => {
      const r = await api.fetch(`${base}/${id}`);
      if (!r.ok) throw await toError(r);
      saveBlob(await r.blob(), `${service}-${id}.zip`);
    },
  });
  const allowed = can(P.SERVICE_BACKUP);
  const backups = list.data?.backups ?? [];
  const offsite = backups.some((b) => b.offsite !== undefined);
  const finished = started !== undefined && backups.some((b) => b.id === started);

  return (
    <>
      <div className="row between">
        <h2>{t('backups.title')}</h2>
        {allowed && (
          <button disabled={create.isPending} onClick={() => create.mutate()}>{t('backups.create')}</button>
        )}
      </div>
      <ErrorBox error={list.error ?? create.error ?? restore.error ?? remove.error ?? download.error} />
      {started && !finished && <p role="status">{t('backups.started', { id: started })}</p>}
      <Loading when={list.isLoading}>
        {backups.length === 0 ? (
          <p className="muted">{t('backups.empty')}</p>
        ) : (
          <table className="responsive">
            <thead>
              <tr>
                <th>{t('backups.date')}</th>
                <th>{t('backups.type')}</th>
                <th>{t('backups.size')}</th>
                {offsite && <th>{t('backups.offsite')}</th>}
                {allowed && <th />}
              </tr>
            </thead>
            <tbody>
              {backups.map((b) => (
                <tr key={b.id}>
                  <td data-label={t('backups.date')}>
                    {new Date(b.created).toLocaleString()}
                    {list.data?.restoring === b.id && ` (${t('backups.restoring')})`}
                  </td>
                  <td data-label={t('backups.type')}>{t(`backups.${b.type}`)}</td>
                  <td data-label={t('backups.size')}>{formatBytes(b.size)}</td>
                  {offsite && (
                    <td data-label={t('backups.offsite')}>{t(b.offsite ? 'backups.copied' : 'backups.notCopied')}</td>
                  )}
                  {allowed && (
                    <td>
                      <div className="row">
                        <button disabled={download.isPending} onClick={() => download.mutate(b.id)}>{t('backups.download')}</button>
                        <ConfirmButton message={t('backups.confirmRestore', { id: b.id })} onConfirm={() => restore.mutate(b.id)}>
                          {t('backups.restore')}
                        </ConfirmButton>
                        <ConfirmButton message={t('common.confirmDelete', { name: b.id })} onConfirm={() => remove.mutate(b.id)}>
                          {t('common.delete')}
                        </ConfirmButton>
                      </div>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Loading>
    </>
  );
}

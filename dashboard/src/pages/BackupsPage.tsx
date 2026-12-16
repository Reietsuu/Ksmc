import { useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toError } from '../api/client';
import { saveBlob } from '../api/templateFiles';
import { useSession } from '../auth/session';
import { BackupTable, type Backup } from '../components/Backups';
import { ErrorBox, Loading } from '../components/ui';

interface Operation {
  type: 'backup' | 'restore';
  id: string;
  running: boolean;
  error: string | null;
}

const BASE = '/api/v1/backups';

/** Sauvegardes du réseau : templates, données des modules, tasks et groupes. */
export default function BackupsPage() {
  const { t } = useTranslation();
  const { api } = useSession();
  const qc = useQueryClient();
  const file = useRef<HTMLInputElement>(null);
  const [restarting, setRestarting] = useState(false);
  const key = ['network-backups'];
  const list = useQuery({
    queryKey: key,
    queryFn: () => api.json<{ operation: Operation | null; backups: Backup[] }>(BASE),
    refetchInterval: 5_000,
  });
  const onSuccess = () => qc.invalidateQueries({ queryKey: key });
  const create = useMutation({ mutationFn: () => api.json(BASE, { method: 'POST' }), onSuccess });
  const restore = useMutation({
    mutationFn: (id: string) => api.json(`${BASE}/${id}/restore`, { method: 'POST' }),
    onSuccess: () => {
      setRestarting(true);
      return onSuccess();
    },
  });
  const remove = useMutation({ mutationFn: (id: string) => api.json(`${BASE}/${id}`, { method: 'DELETE' }), onSuccess });
  const download = useMutation({
    mutationFn: async (id: string) => {
      const r = await api.fetch(`${BASE}/${id}`);
      if (!r.ok) throw await toError(r);
      saveBlob(await r.blob(), `ksmc-${id}.zip`);
    },
  });
  const upload = useMutation({
    mutationFn: async (f: File) => {
      const r = await api.fetch(`${BASE}/upload`, { method: 'POST', body: f });
      if (!r.ok) throw await toError(r);
    },
    onSuccess,
  });
  const op = list.data?.operation;
  // Pendant une restauration, le controller redémarre : son absence est attendue.
  const listError = restarting ? null : list.error;

  return (
    <>
      <div className="row between">
        <h1>{t('networkBackups.title')}</h1>
        <div className="row">
          <input
            ref={file}
            type="file"
            accept=".zip"
            hidden
            aria-label={t('networkBackups.upload')}
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) upload.mutate(f);
              e.target.value = '';
            }}
          />
          <button disabled={upload.isPending} onClick={() => file.current?.click()}>{t('networkBackups.upload')}</button>
          <button disabled={create.isPending || op?.running} onClick={() => create.mutate()}>{t('backups.create')}</button>
        </div>
      </div>
      <p className="muted">{t('networkBackups.help')}</p>
      <ErrorBox error={listError ?? create.error ?? restore.error ?? remove.error ?? download.error ?? upload.error} />
      {restarting && !op?.error && <p role="status">{t('networkBackups.restarting')}</p>}
      {op?.running && !restarting && <p role="status">{t('networkBackups.running', { id: op.id })}</p>}
      {op?.error && <p role="alert">{t('networkBackups.failed', { id: op.id, error: op.error })}</p>}
      <Loading when={list.isLoading}>
        <BackupTable
          backups={list.data?.backups ?? []}
          downloading={download.isPending}
          confirmRestore="networkBackups.confirmRestore"
          onDownload={download.mutate}
          onRestore={restore.mutate}
          onDelete={remove.mutate}
        />
      </Loading>
    </>
  );
}

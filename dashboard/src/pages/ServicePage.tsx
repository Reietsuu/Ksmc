import { Link, useNavigate, useParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useOne, useResourceMutations, type Service, type ServiceStatus } from '../api/resources';
import { useSession } from '../auth/session';
import { P } from '../auth/permissions';
import { Console } from '../components/Console';
import { CodeEditor } from '../components/CodeEditor';
import { toYaml } from '../components/ResourceEditor';
import { ConfirmButton, ErrorBox, Loading, PhaseBadge } from '../components/ui';

/** Octets lisibles : Mo jusqu'à 1 Go, puis Go (base 1024, comme la JVM). */
export function formatBytes(bytes: number): string {
  const mb = bytes / (1024 * 1024);
  if (mb < 1024) return `${Math.round(mb)} Mo`;
  return `${(mb / 1024).toFixed(1).replace(/\.0$/, '')} Go`;
}

/** TPS, tas et GC remontés par le bridge ; rien si aucune valeur n'est connue. */
function Resources({ st }: { st: ServiceStatus }) {
  const { t } = useTranslation();
  const rows: [string, React.ReactNode][] = [];
  if (st.tps != null) rows.push([t('services.tps'), st.tps.toFixed(1)]);
  if (st.heapUsedBytes != null) {
    const max = st.heapMaxBytes;
    rows.push([
      t('services.heap'),
      <span className="row" style={{ gap: '.5rem' }}>
        {max ? (
          <meter min={0} max={max} value={st.heapUsedBytes} high={max * 0.85} aria-label={t('services.heap')} />
        ) : null}
        <span>{formatBytes(st.heapUsedBytes) + (max ? ` / ${formatBytes(max)}` : '')}</span>
      </span>,
    ]);
  }
  if (st.gcTimeMillis != null) {
    rows.push([t('services.gc'), t('services.gcValue', { n: st.gcCount ?? 0, seconds: (st.gcTimeMillis / 1000).toFixed(1) })]);
  }
  if (rows.length === 0) return null;
  return (
    <>
      <h2>{t('services.resources')}</h2>
      <div className="card">
        <table className="responsive" style={{ border: 'none' }}>
          <tbody>
            {rows.map(([k, v]) => (
              <tr key={k}>
                <th style={{ width: '12rem' }}>{k}</th>
                <td data-label={k}>{v}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

export default function ServicePage() {
  const { name } = useParams();
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { can } = useSession();
  const service = useOne<Service>('services', name);
  const { action, remove } = useResourceMutations('services');
  if (!service.data) return <Loading when={service.isLoading}><ErrorBox error={service.error} /></Loading>;
  const s = service.data;
  const st = s.status ?? {};
  const stopped = s.spec.desiredState === 'Stopped';
  const writable = can(P.SERVICE_WRITE);
  const run = (a: string) => action.mutate({ name: s.metadata.name, action: a });

  const facts: [string, React.ReactNode][] = [
    [t('services.task'), s.spec.task ? <Link to={`/tasks/${s.spec.task}`}>{s.spec.task}</Link> : '—'],
    [t('tasks.players'), `${st.onlinePlayers ?? 0}${st.maxPlayers ? '/' + st.maxPlayers : ''}`],
    [t('tasks.version'), st.softwareVersion ?? s.spec.software?.version ?? '—'],
    [t('services.address'), st.address ?? '—'],
    [t('services.pod'), st.podName ?? '—'],
    [t('services.started'), st.startedAt ? new Date(st.startedAt).toLocaleString() : '—'],
    [t('services.restarts'), st.restartCount ?? 0],
  ];
  if (st.message) facts.push([t('services.message'), st.message]);

  return (
    <>
      <div className="row between">
        <h1>
          {s.metadata.name} <PhaseBadge phase={st.phase} />
        </h1>
        <div className="row">
          {stopped ? (
            <button disabled={!writable} onClick={() => run('start')}>{t('services.start')}</button>
          ) : (
            <button disabled={!writable} onClick={() => run('stop')}>{t('services.stop')}</button>
          )}
          <button disabled={!writable} onClick={() => run('restart')}>{t('services.restart')}</button>
          <ConfirmButton
            disabled={!writable}
            message={t('common.confirmDelete', { name: s.metadata.name })}
            onConfirm={() => remove.mutate(s.metadata.name, { onSuccess: () => navigate('/services') })}
          >
            {t('common.delete')}
          </ConfirmButton>
        </div>
      </div>
      <ErrorBox error={action.error ?? remove.error} />
      <div className="card">
        <table className="responsive" style={{ border: 'none' }}>
          <tbody>
            {facts.map(([k, v]) => (
              <tr key={k}>
                <th style={{ width: '12rem' }}>{k}</th>
                <td data-label={k}>{v}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Resources st={st} />
      {can(P.SERVICE_CONSOLE) && (
        <>
          <h2>{t('console.title')}</h2>
          <Console service={s.metadata.name} />
        </>
      )}
      <h2>{t('services.definition')}</h2>
      <CodeEditor value={toYaml(s)} language="yaml" readOnly path={`${s.metadata.name}.yaml`} />
    </>
  );
}

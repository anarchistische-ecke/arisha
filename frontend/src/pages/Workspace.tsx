import { useEffect, useMemo, useRef, useState } from 'react'
import { api, type IntegrationHealth, type Problem, type Session } from '../api/client'
import { Mark } from '../components/Mark'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'
import { IntegrationBanner, IntegrationStatusPage } from './IntegrationStatus'
import { healthTime, statusLabel, useIntegrationStatus, type HealthView } from './integrationHealthModel'
import { JobsTray } from './JobsTray'
import { AddressPage } from './AddressPage'
import { GlobalSearch, type SearchTarget } from './GlobalSearch'
import { OperationalDashboard } from './OperationalDashboard'
import { UserAdministration } from './UserAdministration'
import { HistoryPage } from './HistoryPage'
import { OperationalDictionaries } from './OperationalDictionaries'
import { IssuesPage, type IssueScope } from './IssuesPage'
import { workspaceNavigateEvent } from './useIssueDraftGuard'

type PageKey = 'overview' | 'uutes' | 'devices' | 'issues' | 'reports' | 'history' | 'admin' | 'integrations'

const pages: { key: PageKey; label: string; glyph: string }[] = [
  { key: 'overview', label: 'Обзор', glyph: '⌂' },
  { key: 'uutes', label: 'Адреса и УУТЭ', glyph: '▦' },
  { key: 'devices', label: 'Приборы', glyph: '◫' },
  { key: 'issues', label: 'Неисправности', glyph: '!' },
  { key: 'reports', label: 'Отчёты', glyph: '≡' },
  { key: 'history', label: 'История', glyph: '↺' },
  { key: 'admin', label: 'Администрирование', glyph: '⚙' },
]

export function Workspace({ session, onSignedOut }: { session: Session; onSignedOut: () => void }) {
  const [page, setPage] = useState<PageKey>('overview')
  const [searchTarget, setSearchTarget] = useState<(SearchTarget & { revision: number }) | null>(null)
  const [issueScope, setIssueScope] = useState<(IssueScope & { revision: number }) | null>(null)
  const [jobsOpen, setJobsOpen] = useState(false)
  const jobsButton = useRef<HTMLButtonElement>(null)
  const [menuOpen, setMenuOpen] = useState(false)
  const integrationStatus = useIntegrationStatus()
  const visiblePages = useMemo(() => pages.filter((item) =>
    item.key !== 'admin' || session.permissions.includes('integrations.manage') || session.permissions.includes('users.manage')), [session.permissions])

  function navigate(next: PageKey, target: SearchTarget | null = null) {
    if (!window.dispatchEvent(new Event(workspaceNavigateEvent, { cancelable: true }))) return
    setIssueScope(null)
    setSearchTarget(target ? { ...target, revision: (searchTarget?.revision ?? 0) + 1 } : null); setPage(next)
  }
  function openIssues(scope: IssueScope) {
    if (!window.dispatchEvent(new Event(workspaceNavigateEvent, { cancelable: true }))) return
    setSearchTarget(null); setIssueScope(current => ({ ...scope, revision: (current?.revision ?? 0) + 1 })); setPage('issues')
  }
  async function logout() {
    if (!window.dispatchEvent(new Event(workspaceNavigateEvent, { cancelable: true }))) return
    await api<void>('/session/logout', { method: 'POST' })
    onSignedOut()
  }

  return (
    <div className="workspace">
      <header className="topbar">
        <div className="brand top-brand"><Mark /><span>УУТЭ</span><small>Operations</small></div>
        {session.permissions.includes('inventory.read') && <GlobalSearch onOpen={target => {
          navigate(target.kind === 'ISSUE' ? 'issues' : target.kind === 'DEVICE' ? 'devices' : 'uutes', target)
        }} />}
        <div className="top-actions">
          {session.permissions.includes('readings.read') && <button ref={jobsButton} className="icon-button" aria-label="Фоновые задания" title="Фоновые задания"
            aria-expanded={jobsOpen} aria-controls="jobs-tray" onClick={() => setJobsOpen(value => !value)}>◷</button>}
          <div className="user-menu">
            <button onClick={() => setMenuOpen((value) => !value)} aria-expanded={menuOpen}>
              <span className="avatar">{session.displayName?.slice(0, 1).toUpperCase()}</span>
              <span><strong>{session.displayName}</strong><small>{roleLabel(session.roles[0])}</small></span>
              <span aria-hidden="true">⌄</span>
            </button>
            {menuOpen && <div className="menu-popover"><button onClick={logout}>Выйти из системы</button></div>}
          </div>
        </div>
      </header>

      {jobsOpen && <JobsTray session={session} onClose={() => { setJobsOpen(false); jobsButton.current?.focus() }} />}
      <aside className="sidebar">
        <nav aria-label="Основная навигация">
          {visiblePages.map((item) => (
            <button key={item.key} className={page === item.key ? 'active' : ''} onClick={() => navigate(item.key)}>
              <span className="nav-glyph" aria-hidden="true">{item.glyph}</span>{item.label}
            </button>
          ))}
        </nav>
        <button className="integration-summary" onClick={() => navigate('integrations')} aria-label={`Состояние интеграций: ${statusLabel(integrationStatus)}`}>
          <span className={`status-dot ${integrationStatus.failed || integrationStatus.health?.state === 'UNAVAILABLE' ? 'error' : 'warning'}`} aria-hidden="true" />
          <span><strong>Интеграции</strong><small>{statusLabel(integrationStatus)}</small></span>
        </button>
      </aside>

      <main className="main-content">
        {(page === 'uutes' || page === 'devices') && <IntegrationBanner view={integrationStatus} onOpen={() => navigate('integrations')} />}
        {page === 'overview' && <Overview view={integrationStatus} onHealth={() => navigate('integrations')} onHistory={() => navigate('history')} />}
        {page === 'integrations' && <IntegrationStatusPage view={integrationStatus} canManage={session.permissions.includes('integrations.manage')} />}
        {page === 'uutes' && (searchTarget?.kind === 'ADDRESS'
          ? <AddressPage key={`${searchTarget.id}:${searchTarget.revision}`} id={searchTarget.id} onBack={() => setSearchTarget(null)} />
          : <UuteRegistry onOpenIssues={id => openIssues({ uuteId: id })} key={searchTarget ? `${searchTarget.id}:${searchTarget.revision}` : 'registry'} session={session} initialDetailId={searchTarget?.kind === 'UUTE' ? searchTarget.id : undefined} />)}
        {page === 'devices' && <DeviceRegistry onOpenIssues={id => openIssues({ deviceId: id })} key={searchTarget ? `${searchTarget.id}:${searchTarget.revision}` : 'registry'} session={session} initialDetailId={searchTarget?.kind === 'DEVICE' ? searchTarget.id : undefined} />}
        {page === 'history' && <HistoryPage />}
        {page === 'issues' && <IssuesPage key={searchTarget ? `${searchTarget.id}:${searchTarget.revision}` : issueScope ? `scope:${issueScope.revision}` : 'issues'} initialScope={issueScope ?? undefined} initialDetailId={searchTarget?.kind === 'ISSUE' ? searchTarget.id : undefined} session={session} onUute={id => navigate('uutes', { kind: 'UUTE', id })} onDevice={id => navigate('devices', { kind: 'DEVICE', id })} />}
        {page === 'reports' && <ModulePage page={page} />}
        {page === 'admin' && <AdminPage session={session} />}
      </main>
    </div>
  )
}

function Overview({ view, onHealth, onHistory }: { view: HealthView; onHealth: () => void; onHistory: () => void }) {
  return (
    <>
      <div className="page-heading">
        <div><p className="breadcrumbs">Главная</p><h1>Обзор</h1><p>Добро пожаловать в операционное пространство УУТЭ.</p></div>
        <p className="today">{new Intl.DateTimeFormat('ru-RU', { dateStyle: 'long', timeZone: 'Europe/Moscow' }).format(new Date())}</p>
      </div>
      <IntegrationBanner view={view} onOpen={onHealth} />

      <section className="metric-grid" aria-label="Основные показатели">
        <Metric title="Всего УУТЭ" value="—" detail="Сводный показатель пока не рассчитан" accent="forest" />
        <Metric title="Требуют внимания" value="—" detail="Нет оперативных данных" accent="amber" />
        <Metric title="Открытые неисправности" value="—" detail="Модуль готов к наполнению" accent="rust" />
        <Metric title="Ближайшая поверка" value="—" detail="Даты приборов недоступны" accent="blue" />
      </section>

      <section className="overview-grid">
        <article className="panel wide-panel">
          <div className="panel-heading"><div><p className="eyebrow dark">ОПЕРАЦИОННАЯ КАРТИНА</p><h2>Состояние УУТЭ</h2></div><span className="panel-note">Данные Vzljot</span></div>
          <div className="empty-visual"><div className="rings"><span /><span /><span /></div><h3>Сводка ещё не рассчитана</h3><p>Реестры доступны в разделах «Адреса и УУТЭ» и «Приборы».</p></div>
        </article>
        <article className="panel attention-panel">
          <div className="panel-heading"><div><p className="eyebrow dark">КОНТРОЛЬ</p><h2>Требует внимания</h2></div></div>
          <ul className="attention-list">
            <li><span className="list-icon amber">↯</span><div><strong>Свежесть данных</strong><small>Подробности в состоянии интеграций</small></div><b>—</b></li>
            <li><span className="list-icon rust">!</span><div><strong>Высокий приоритет</strong><small>Неисправности не импортированы</small></div><b>—</b></li>
            <li><span className="list-icon blue">↺</span><div><strong>Конфликты синхронизации</strong><small>Сверка Google Sheet ещё не выполняется</small></div><b>—</b></li>
          </ul>
        </article>
      </section>

      <section className="panel recent-panel">
        <div className="panel-heading"><div><p className="eyebrow dark">ЖУРНАЛ ИЗМЕНЕНИЙ</p><h2>История операций</h2></div><button className="text-button" onClick={onHistory}>Вся история →</button></div>
        <div className="empty-row"><span className="empty-icon">↺</span><div><strong>Наблюдения и ваши операции</strong><p>Откройте журнал для поиска событий и сравнения значений.</p></div></div>
      </section>
    </>
  )
}

function Metric({ title, value, detail, accent }: { title: string; value: string; detail: string; accent: string }) {
  return <article className={`metric ${accent}`}><div className="metric-top"><span>{title}</span><i /></div><strong>{value}</strong><p>{detail}</p></article>
}

const moduleCopy: Record<'issues' | 'reports', { title: string; description: string; phase: string }> = {
  issues: { title: 'Неисправности', description: 'Структурированный жизненный цикл будет включён после базового импорта УУТЭ.', phase: 'Этап 2 · Операционный процесс' },
  reports: { title: 'Отчёты', description: 'TGK01 останется недоступен до проверки совместимости по золотым файлам.', phase: 'Этап 4 · Совместимость' },
}

function ModulePage({ page }: { page: 'issues' | 'reports' }) {
  const copy = moduleCopy[page]
  return <><div className="page-heading"><div><p className="breadcrumbs">Главная / {copy.title}</p><h1>{copy.title}</h1><p>{copy.description}</p></div><span className="phase-pill">{copy.phase}</span></div><section className="panel module-empty"><div className="module-symbol">◇</div><h2>Модуль подготовлен</h2><p>Пустое состояние показано намеренно: реальные внешние данные не используются до завершения проверки и сопоставления.</p></section></>
}

function AdminPage({ session }: { session: Session }) {
  const [health, setHealth] = useState<IntegrationHealth | null>(null)
  const [problem, setProblem] = useState<Problem | null>(null)
  useEffect(() => {
    if (!session.permissions.includes('integrations.manage')) return
    const controller = new AbortController()
    api<IntegrationHealth>('/administration/integration-health', { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setHealth(value) })
      .catch(error => { if (!controller.signal.aborted) setProblem(error) })
    return () => controller.abort()
  }, [session.permissions])
  return <><div className="page-heading"><div><p className="breadcrumbs">Главная / Администрирование</p><h1>Администрирование</h1><p>Учётные записи, роли и состояние интеграций.</p></div></div>
    {session.permissions.includes('users.manage') && <UserAdministration session={session} />}
    {session.permissions.includes('dictionaries.manage') && <OperationalDictionaries />}
    {session.permissions.includes('integrations.manage') && <OperationalDashboard />}
    {problem && <div className="alert error" role="alert">{problem.detail}</div>}
    {session.permissions.includes('integrations.manage') && <section className="panel admin-panel"><div className="panel-heading"><div><p className="eyebrow dark">БЕЗОПАСНОСТЬ</p><h2>Интеграции</h2></div></div>
      {!health ? <p className="muted">{problem ? 'Сведения недоступны.' : 'Загружаем состояние…'}</p> : <div className="capability-list">
        <p className="muted">Переключатели конфигурации не подтверждают работоспособность подключения.</p>
        <IntegrationRow name="Vzljot / MSSQL · чтение" enabled={health.vzljotReadEnabled} />
        <IntegrationRow name="Vzljot / MSSQL · запись" enabled={health.vzljotWriteEnabled} locked />
        <IntegrationRow name="Google Sheet · синхронизация" enabled={health.googleSheetsEnabled} />
      </div>}
      <div className="safety-note"><strong>Запись во Vzljot заблокирована кодом конфигурации.</strong><p>Её нельзя включить переменной окружения до реализации и проверки отдельного capability-gate.</p></div>
    </section>}
    {health && <section className="panel health-panel"><h2>Сохранённая диагностика</h2>
      <p className="muted">Исторические результаты discovery не являются текущей проверкой соединения.</p>
      {health.installations.length === 0 && <p>Инсталляции пока не зарегистрированы.</p>}
      {health.installations.map(installation => <article className="installation-evidence" key={installation.id}>
        <h3>{installation.code}{installation.synthetic && ' · Учебные данные'}</h3>
        <dl className="health-facts">
          <div><dt>Версия Vzljot</dt><dd>{installation.productVersion ?? 'Не определена'}</dd></div>
          <div><dt>Версия сопоставления</dt><dd>{installation.mappingVersion ?? 'Не определена'}</dd></div>
          <div><dt>Отпечаток схемы</dt><dd><code>{installation.schemaFingerprint ?? 'Не определён'}</code></dd></div>
          <div><dt>Discovery</dt><dd>{healthTime(installation.lastDiscoveryAt)}</dd></div>
          <div><dt>Последнее успешное соединение</dt><dd>{healthTime(installation.lastSuccessfulConnectionAt)}</dd></div>
        </dl>
      </article>)}
      {health.capabilities.map((capability, index) => <details className="capability-evidence" key={`${capability.integration}-${capability.capability}-${index}`}>
        <summary>{capability.integration} / {capability.capability} · {capability.state}</summary>
        <p>Проверено: {healthTime(capability.checkedAt)}</p><pre>{capability.evidence}</pre>
      </details>)}
    </section>}</>
}

function IntegrationRow({ name, enabled, locked = false }: { name: string; enabled: boolean; locked?: boolean }) {
  return <div className="integration-row"><span className="status-dot warning" /><strong>{name}</strong><span className="state-pill">{locked ? 'Заблокировано' : enabled ? 'Подключение запрошено' : 'Отключено'}</span>{locked && <span className="lock-note">зафиксировано</span>}</div>
}

function roleLabel(role?: string) {
  return ({ VIEWER: 'Наблюдатель', OPERATOR: 'Оператор', DEVICE_MANAGER: 'Специалист по приборам', REPORT_MANAGER: 'Менеджер отчётов', ADMINISTRATOR: 'Администратор' } as Record<string, string>)[role ?? ''] ?? 'Сотрудник'
}

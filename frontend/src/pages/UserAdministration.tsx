import { useState } from 'react'
import { api, sessionChangedEvent, type AdminUser, type AdminUserAuditPage, type AdminUserPage, type Problem, type Session } from '../api/client'
import { healthTime } from './integrationHealthModel'
import { useInventoryPage } from './useInventoryPage'
import { InventoryNavigation } from './InventoryNavigation'
import { useNarrowRegistry } from './useNarrowRegistry'

const roleLabels = { VIEWER: 'Наблюдатель', OPERATOR: 'Оператор', DEVICE_MANAGER: 'Специалист по приборам', REPORT_MANAGER: 'Менеджер отчётов', ADMINISTRATOR: 'Администратор' }
const eventLabels: Record<string, string> = { USER_CREATED: 'Учётная запись создана', USER_UPDATED: 'Профиль и права изменены', USER_PASSWORD_RESET: 'Пароль сброшен', USER_SESSIONS_REVOKED: 'Сессии отозваны' }
type Action = 'create' | 'update' | 'reset' | 'revoke'
const actionLabels = { create: 'Создать учётную запись', update: 'Изменить профиль и права', reset: 'Сбросить пароль', revoke: 'Отозвать все сессии' }

function AccountStatus({ user }: { user: AdminUser }) {
  return <>{user.enabled ? 'Включена' : 'Отключена'}{user.forcePasswordChange && <small>Требуется смена пароля</small>}{user.lockedUntil && <small>Блокировка до {healthTime(user.lockedUntil)}</small>}</>
}

function AccountActions({ user, session, onEdit, onAudit }: {
  user: AdminUser; session: Session; onEdit: (action: Action, user: AdminUser) => void; onAudit: (user: AdminUser) => void;
}) {
  return <div className="account-actions">
    <button className="text-button" onClick={() => onEdit('update', user)}>Профиль и права</button>
    {user.id !== session.id && <button className="text-button" onClick={() => onEdit('reset', user)}>Сбросить пароль</button>}
    <button className="text-button" onClick={() => onEdit('revoke', user)}>Отозвать сессии</button>
    <button className="text-button" onClick={() => onAudit(user)}>Журнал аккаунта</button>
  </div>
}

export function UserAdministration({ session }: { session: Session }) {
  const [query, setQuery] = useState('')
  const [submitted, setSubmitted] = useState('')
  const [edit, setEdit] = useState<{ action: Action; user?: AdminUser } | null>(null)
  const [audit, setAudit] = useState<AdminUser | null>(null)
  const [notice, setNotice] = useState('')
  const page = useInventoryPage<AdminUserPage>(`/administration/users?${new URLSearchParams({ limit: '25', ...(submitted ? { q: submitted } : {}) })}`)
  const narrow = useNarrowRegistry()
  const openEdit = (action: Action, user: AdminUser) => { setEdit({ action, user }); setNotice('') }
  return <section className="panel health-panel user-administration" aria-label="Пользователи и роли">
    <div className="panel-heading"><h2>Пользователи и роли</h2><button className="secondary" onClick={() => { setEdit({ action: 'create' }); setNotice('') }}>Создать учётную запись</button></div>
    <p className="muted">Локальные учётные записи. Создание и сброс требуют смены временного пароля при входе.</p>
    <form className="registry-search" onSubmit={event => { event.preventDefault(); setSubmitted(query.trim()); page.reset() }}>
      <label>Логин или имя<input value={query} maxLength={120} onChange={event => setQuery(event.target.value)} /></label>
      <button className="secondary">Найти пользователя</button><button className="secondary" type="button" onClick={page.reset}>Обновить пользователей</button>
    </form>
    {notice && <p role="status">{notice}</p>}
    {page.loading && <p role="status">Загружаем пользователей…</p>}
    {page.data && !narrow && <div className="table-scroll"><table className="registry-table"><thead><tr><th>Учётная запись</th><th>Роли</th><th>Состояние</th><th>Сессии</th><th>Действия</th></tr></thead>
      <tbody>{page.data.items.map(user => <tr key={user.id}>
        <td><strong>{user.displayName}</strong><small>{user.username}{user.id === session.id ? ' · Вы' : ''}</small></td>
        <td>{user.roles.map(role => roleLabels[role]).join(', ')}</td>
        <td><AccountStatus user={user} /></td>
        <td>{user.activeSessionCount}</td><td><AccountActions user={user} session={session} onEdit={openEdit} onAudit={setAudit} /></td>
      </tr>)}</tbody></table>{page.data.items.length === 0 && <p>Пользователи не найдены.</p>}</div>}
    {page.data && narrow && <ul className="account-list">
      {page.data.items.map(user => <li key={user.id} className="account-list-item">
        <div className="account-list-heading"><strong>{user.displayName}</strong><small>{user.username}{user.id === session.id ? ' · Вы' : ''}</small></div>
        <dl className="account-list-facts">
          <dt>Роли</dt><dd>{user.roles.map(role => roleLabels[role]).join(', ')}</dd>
          <dt>Состояние</dt><dd><AccountStatus user={user} /></dd>
          <dt>Сессии</dt><dd>{user.activeSessionCount}</dd>
        </dl>
        <AccountActions user={user} session={session} onEdit={openEdit} onAudit={setAudit} />
      </li>)}
      {page.data.items.length === 0 && <li>Пользователи не найдены.</li>}
    </ul>}
    <InventoryNavigation {...page} hasNext={!!page.data?.nextCursor} />
    {edit && <AccountForm key={`${edit.action}:${edit.user?.id ?? 'new'}`} action={edit.action} user={edit.user} self={edit.user?.id === session.id}
      onClose={() => setEdit(null)} onRefresh={page.reset} onSaved={user => {
        setEdit(null); setNotice('Изменения сохранены.'); page.reset(); setAudit(null)
        if (user.id === session.id) window.dispatchEvent(new Event(sessionChangedEvent))
      }} />}
    {audit && <AccountAudit key={audit.id} user={audit} onClose={() => setAudit(null)} />}
  </section>
}


function AccountForm({ action, user, self, onClose, onSaved, onRefresh }: {
  action: Action; user?: AdminUser; self: boolean; onClose: () => void; onSaved: (user: AdminUser) => void; onRefresh: () => void;
}) {
  const [username, setUsername] = useState('')
  const [displayName, setDisplayName] = useState(user?.displayName ?? '')
  const [roles, setRoles] = useState<AdminUser['roles']>(user?.roles ?? ['VIEWER'])
  const [enabled, setEnabled] = useState(user?.enabled ?? true)
  const [temporaryPassword, setTemporaryPassword] = useState('')
  const [adminPassword, setAdminPassword] = useState('')
  const [reason, setReason] = useState('')
  const [confirmed, setConfirmed] = useState(false)
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<Problem | null>(null)
  const stale = problem?.code === 'VERSION_CONFLICT'
  async function submit() {
    setBusy(true); setProblem(null)
    try {
      const proof = await api<{ proof: string }>('/session/reauthenticate', { method: 'POST', body: JSON.stringify({ password: adminPassword, action: 'users.manage' }) })
      setAdminPassword('')
      const common = { reason: reason.trim(), reauthenticationProof: proof.proof, ...(user ? { expectedVersion: user.version } : {}) }
      const path = action === 'create' ? '/administration/users' : `/administration/users/${user!.id}${action === 'reset' ? '/reset-password' : action === 'revoke' ? '/revoke-sessions' : ''}`
      const body = action === 'create' ? { ...common, username: username.trim(), displayName: displayName.trim(), roles, temporaryPassword }
        : action === 'update' ? { ...common, displayName: displayName.trim(), enabled, roles }
        : action === 'reset' ? { ...common, temporaryPassword } : common
      const saved = await api<AdminUser>(path, { method: action === 'update' ? 'PUT' : 'POST', body: JSON.stringify(body) })
      setTemporaryPassword(''); onSaved(saved)
    } catch (failure) { setProblem(failure as Problem) }
    finally { setBusy(false); setAdminPassword(''); setTemporaryPassword('') }
  }
  return <section className="account-form" aria-label={actionLabels[action]}>
    <h3>{actionLabels[action]}{user ? `: ${user.username}` : ''}</h3>
    <form onSubmit={event => { event.preventDefault(); if (!busy && !stale) void submit() }}>
      <fieldset className="account-form-fields" disabled={busy}>
      {action === 'create' && <label>Новый логин<input required maxLength={120} value={username} autoComplete="off" onChange={event => setUsername(event.target.value)} /></label>}
      {(action === 'create' || action === 'update') && <>
        <label>Имя сотрудника<input required maxLength={200} value={displayName} onChange={event => setDisplayName(event.target.value)} /></label>
        {self ? <p className="muted">Собственные роли и состояние сохраняются. Их изменяет другой администратор.</p> : <>
          {action === 'update' && <label className="checkbox-label"><input type="checkbox" checked={enabled} onChange={event => setEnabled(event.target.checked)} />Учётная запись включена</label>}
          <fieldset><legend>Роли сотрудника</legend>{Object.entries(roleLabels).map(([role, label]) => <label className="checkbox-label" key={role}>
            <input type="checkbox" checked={roles.includes(role as AdminUser['roles'][number])} onChange={event => setRoles(current => event.target.checked ? [...current, role as AdminUser['roles'][number]] : current.filter(value => value !== role))} />{label}
          </label>)}</fieldset>
        </>}
      </>}
      {(action === 'create' || action === 'reset') && <label>Временный пароль<input type="password" required minLength={12} maxLength={2048} autoComplete="new-password" value={temporaryPassword} onChange={event => setTemporaryPassword(event.target.value)} /></label>}
      {(action === 'create' || action === 'reset') && <p className="muted">Выберите уникальный пароль или парольную фразу от 12 символов. Распространённые и известные скомпрометированные пароли отклоняются.</p>}
      {action === 'update' && <p className="safety-note">Изменение ролей или состояния отзовёт все сессии сотрудника.</p>}
      {action === 'reset' && <p className="safety-note">Все сессии будут отозваны; при следующем входе потребуется сменить временный пароль.</p>}
      {action === 'revoke' && <p className="safety-note">Сотрудник выйдет из всех сессий.{self && ' Вы также выйдете из текущей сессии.'}</p>}
      <label>Причина изменения<textarea required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} /></label>
      <label>Ваш пароль администратора<input type="password" required maxLength={1024} autoComplete="current-password" value={adminPassword} onChange={event => setAdminPassword(event.target.value)} /></label>
      <label className="checkbox-label"><input type="checkbox" required checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />Подтверждаю действие и выбранные права</label>
      {problem && <p role="alert">{problem.detail || 'Не удалось выполнить действие.'}</p>}
      {stale && <button type="button" className="secondary" onClick={() => { onRefresh(); onClose() }}>Обновить сведения и открыть заново</button>}
      <div className="account-actions"><button className="primary" disabled={busy || stale || !confirmed || ((action === 'create' || action === 'update') && !roles.length)}>{busy ? 'Сохраняем…' : 'Подтвердить действие'}</button>
        <button type="button" className="secondary" disabled={busy} onClick={onClose}>Отмена</button></div>
      </fieldset>
    </form>
  </section>
}

function AccountAudit({ user, onClose }: { user: AdminUser; onClose: () => void }) {
  const page = useInventoryPage<AdminUserAuditPage>(`/administration/users/${user.id}/audit?limit=25`)
  return <section className="account-audit" aria-label="Журнал учётной записи"><div className="panel-heading"><h3>Журнал аккаунта: {user.username}</h3><button className="secondary" onClick={onClose}>Закрыть журнал аккаунта</button></div>
    {page.loading && <p role="status">Загружаем журнал…</p>}
    {page.data?.items.map(event => <details key={event.id}><summary>{eventLabels[event.eventType] ?? event.eventType} · {healthTime(event.occurredAt)}</summary>
      <p>{event.actorName ?? 'Неизвестный сотрудник'} · Причина: {event.reason}</p>
      <div className="account-audit-values">{[event.beforeValues, event.afterValues].map((value, index) => <div key={index}><strong>{index ? 'После' : 'До'}</strong>
        {value ? <p>{value.displayName} · {value.enabled ? 'Включена' : 'Отключена'} · {value.roles.map(role => roleLabels[role]).join(', ')} · Версия {value.version}{value.forcePasswordChange && ' · Требуется смена пароля'}</p> : <p>Запись отсутствовала</p>}
      </div>)}</div>
    </details>)}
    {page.data?.items.length === 0 && <p>Событий управления аккаунтом нет.</p>}
    <InventoryNavigation {...page} hasNext={!!page.data?.nextCursor} />
  </section>
}

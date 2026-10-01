import { FormEvent, useState } from 'react'
import { api, type Problem, type Session } from '../api/client'
import { Mark } from '../components/Mark'

export function ChangePasswordPage({ session, onChanged, onSignedOut }: { session: Session; onChanged: (value: Session) => void; onSignedOut: () => void }) {
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [repeatPassword, setRepeatPassword] = useState('')
  const [problem, setProblem] = useState<Problem | null>(null)
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (newPassword !== repeatPassword) {
      setProblem({ type: 'about:blank', title: 'Ошибка', status: 422, detail: 'Новые пароли не совпадают.',
        code: 'PASSWORDS_DIFFER', fieldErrors: [], correlationId: crypto.randomUUID() })
      return
    }
    setBusy(true)
    setProblem(null)
    try {
      onChanged(await api<Session>('/session/change-password', {
        method: 'POST', body: JSON.stringify({ currentPassword, newPassword }),
      }))
    } catch (error) {
      setProblem(error as Problem)
    } finally {
      setBusy(false)
    }
  }

  async function logout() {
    setBusy(true)
    try { await api<void>('/session/logout', { method: 'POST' }); onSignedOut() }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false) }
  }

  return (
    <main className="account-page">
      <section className="account-card">
        <div className="brand account-brand"><Mark /><span>УУТЭ</span></div>
        <p className="eyebrow dark">ЗАЩИТА УЧЁТНОЙ ЗАПИСИ</p>
        <h1>Смените временный пароль</h1>
        <p className="muted">Здравствуйте, {session.displayName}. Задайте пароль или парольную фразу от 12 до 1024 символов. Распространённые и известные скомпрометированные пароли отклоняются.</p>
        {problem && <div className="alert error" role="alert"><strong>Пароль не изменён</strong><span>{problem.detail}</span></div>}
        <form onSubmit={submit}>
          <label>Текущий пароль<input type="password" autoComplete="current-password" required value={currentPassword}
            onChange={(event) => setCurrentPassword(event.target.value)} /></label>
          <label>Новый пароль<input type="password" autoComplete="new-password" minLength={12} required value={newPassword}
            onChange={(event) => setNewPassword(event.target.value)} /></label>
          <label>Повторите новый пароль<input type="password" autoComplete="new-password" minLength={12} required value={repeatPassword}
            onChange={(event) => setRepeatPassword(event.target.value)} /></label>
          <button className="primary full" disabled={busy}>{busy ? 'Сохраняем…' : 'Сохранить и продолжить'}</button>
        </form>
        <button type="button" className="full" disabled={busy} onClick={logout}>Выйти из системы</button>
      </section>
    </main>
  )
}

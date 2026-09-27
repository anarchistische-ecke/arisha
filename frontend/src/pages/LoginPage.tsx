import { FormEvent, useEffect, useState } from 'react'
import { api, type Problem, type Session } from '../api/client'
import { Mark } from '../components/Mark'

interface Props {
  initialProblem: Problem | null
  onAuthenticated: (session: Session) => void
}

export function LoginPage({ initialProblem, onAuthenticated }: Props) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [problem, setProblem] = useState<Problem | null>(initialProblem)
  const [submitting, setSubmitting] = useState(false)
  const [serviceAvailable, setServiceAvailable] = useState<boolean | null>(null)

  useEffect(() => {
    fetch('/actuator/health')
      .then((response) => setServiceAvailable(response.ok))
      .catch(() => setServiceAvailable(false))
  }, [])

  async function submit(event: FormEvent) {
    event.preventDefault()
    setProblem(null)
    setSubmitting(true)
    try {
      const session = await api<Session>('/session/login', {
        method: 'POST',
        body: JSON.stringify({ username, password }),
      })
      onAuthenticated(session)
    } catch (error) {
      setProblem(error as Problem)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <main className="login-page">
      <section className="login-story" aria-label="О платформе">
        <div className="story-content">
          <div className="brand lockup"><Mark /><span>УУТЭ</span></div>
          <p className="eyebrow">ОПЕРАЦИОННАЯ ПЛАТФОРМА</p>
          <h1>Работа с узлами учёта — в одном пространстве.</h1>
          <p className="story-lead">Приборы, показания, неисправности и отчёты с прозрачной историей изменений.</p>
        </div>
        <div className="story-grid" aria-hidden="true">
          <span /><span /><span /><span /><span /><span />
        </div>
        <p className="environment-label">Внутренняя сеть · Europe/Moscow</p>
      </section>

      <section className="login-panel">
        <div className="login-card">
          <div className="mobile-brand brand"><Mark /><span>УУТЭ</span></div>
          <p className="eyebrow dark">ДОБРО ПОЖАЛОВАТЬ</p>
          <h2>Вход в систему</h2>
          <p className="muted">Используйте вашу локальную учётную запись.</p>

          {problem && (
            <div className="alert error" role="alert" tabIndex={-1}>
              <strong>Не удалось войти</strong>
              <span>{problem.detail}</span>
              <small>Код обращения: {problem.correlationId}</small>
            </div>
          )}

          <form onSubmit={submit}>
            <label>
              Логин
              <input autoComplete="username" value={username} onChange={(event) => setUsername(event.target.value)}
                     placeholder="Введите логин" maxLength={120} required autoFocus />
            </label>
            <label>
              Пароль
              <input type="password" autoComplete="current-password" value={password}
                     onChange={(event) => setPassword(event.target.value)} placeholder="Введите пароль" required />
            </label>
            <button className="primary full" type="submit" disabled={submitting || serviceAvailable === false}>
              {submitting ? 'Проверяем…' : 'Войти'}
            </button>
          </form>

          <div className={`service-status ${serviceAvailable === false ? 'down' : ''}`} role="status">
            <span className="status-dot" />
            {serviceAvailable === null && 'Проверяем доступность сервиса…'}
            {serviceAvailable === true && 'Сервис доступен'}
            {serviceAvailable === false && 'Сервис временно недоступен'}
          </div>
        </div>
      </section>
    </main>
  )
}


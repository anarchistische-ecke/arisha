import { useEffect, useState } from 'react'
import { api, passwordChangeRequiredEvent, sessionChangedEvent, type Problem, type Session } from './api/client'
import { LoginPage } from './pages/LoginPage'
import { ChangePasswordPage } from './pages/ChangePasswordPage'
import { Workspace } from './pages/Workspace'

export default function App() {
  const [session, setSession] = useState<Session | null>(null)
  const [loading, setLoading] = useState(true)
  const [problem, setProblem] = useState<Problem | null>(null)

  useEffect(() => {
    let active = true
    const controller = new AbortController()
    api<Session>('/session', { signal: controller.signal })
      .then(value => { if (active) setSession(value) })
      .catch(error => { if (active) setProblem(error) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false; controller.abort() }
  }, [])

  useEffect(() => {
    let active = true
    let pending = false
    const refresh = () => {
      if (pending) return
      pending = true
      // Hide the workspace immediately while authoritative session state refreshes.
      setLoading(true)
      api<Session>('/session').then(value => { if (active) setSession(value) })
        .catch(error => { if (active) { setProblem(error); setSession(null) } })
        .finally(() => { pending = false; if (active) setLoading(false) })
    }
    window.addEventListener(passwordChangeRequiredEvent, refresh)
    window.addEventListener(sessionChangedEvent, refresh)
    return () => { active = false; window.removeEventListener(passwordChangeRequiredEvent, refresh); window.removeEventListener(sessionChangedEvent, refresh) }
  }, [])

  if (loading) {
    return (
      <main className="center-state" aria-live="polite">
        <span className="spinner" aria-hidden="true" />
        <p>Открываем рабочее пространство…</p>
      </main>
    )
  }

  if (!session?.authenticated) {
    return <LoginPage initialProblem={problem} onAuthenticated={setSession} />
  }

  if (session.forcePasswordChange) {
    return <ChangePasswordPage session={session} onChanged={setSession} onSignedOut={() => setSession(null)} />
  }

  return <Workspace session={session} onSignedOut={() => setSession(null)} />
}


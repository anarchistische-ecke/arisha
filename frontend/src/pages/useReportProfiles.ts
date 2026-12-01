import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'

type Profile = components['schemas']['ReportProfile']

export function useReportProfiles() {
  const [profiles, setProfiles] = useState<Profile[] | null>(null)
  const [failed, setFailed] = useState(false)
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    api<Profile[]>('/report-profiles', {
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
    })
      .then(items => { if (!controller.signal.aborted) setProfiles(items) })
      .catch(() => { if (!controller.signal.aborted) setFailed(true) })
    return () => controller.abort()
  }, [revision])

  return {
    profiles, failed, reload: () => {
      setFailed(false)
      setRevision(value => value + 1)
    },
  }
}

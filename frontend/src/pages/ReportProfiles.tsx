import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'

type Profile = components['schemas']['ReportProfile']

export function ReportProfiles() {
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

  return <section className="panel health-panel report-profiles" aria-labelledby="report-profiles-heading">
    <h2 id="report-profiles-heading">Профили отчётов</h2>
    {!profiles && !failed && <p role="status">Загружаем профили…</p>}
    {failed && <div role="alert">
      <p>Не удалось загрузить профили отчётов.</p>
      <button type="button" className="secondary" onClick={() => {
        setFailed(false)
        setRevision(value => value + 1)
      }}>Повторить загрузку</button>
    </div>}
    {profiles?.length === 0 && <p>Профили отчётов ещё не добавлены.</p>}
    {profiles?.map(profile => <article key={profile.id}>
      <h3>{profile.displayName} · версия {profile.version}</h3>
      <p>Ожидается сверка с эталонными отчётами.</p>
      <p>Формат файла — {profile.definition.encoding}, {profile.definition.lineEnding}.</p>
      <details>
        <summary>Типы приборов и схемы по эталонному исходному коду</summary>
        <table className="report-profile-combinations">
          <thead><tr><th scope="col">Тип прибора</th><th scope="col">Схема</th><th scope="col">Поддержка в эталоне</th><th scope="col">Столбцы</th></tr></thead>
          <tbody>{profile.definition.combinations.map(item => <tr key={item.deviceType + '/' + item.scheme}>
            <th scope="row">{item.deviceType}</th>
            <td>{item.scheme}</td>
            <td>{item.supportedByReference ? 'Да' : 'Нет'}</td>
            <td>{item.columnCount ?? '—'}</td>
          </tr>)}</tbody>
        </table>
      </details>
    </article>)}
  </section>
}

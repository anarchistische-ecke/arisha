import type { useReportProfiles } from './useReportProfiles'

export function ReportProfiles({ catalog }: { catalog: ReturnType<typeof useReportProfiles> }) {
  const { profiles, failed, reload } = catalog
  return <section className="panel health-panel report-profiles" aria-labelledby="report-profiles-heading">
    <h2 id="report-profiles-heading">Профили отчётов</h2>
    {!profiles && !failed && <p role="status">Загружаем профили…</p>}
    {failed && <div role="alert">
      <p>Не удалось загрузить профили отчётов.</p>
      <button type="button" className="secondary" onClick={reload}>Повторить загрузку</button>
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

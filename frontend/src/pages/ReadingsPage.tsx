import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from 'react'
import { api, type Device, type Problem, type ReadingChannels, type ReadingPage as Page,
  type ReadingQuery, type ReadingChannel, type ReadingRow, type Session } from '../api/client'
import { ReadingExports } from './ReadingExports'
import { chartSegments, formatReadingTime, moscowInput, moscowInstant, numericLabel, qualityLabels } from './readingsModel'

export function ReadingsPage({ device, session, onBack, fromUnit = false }: { fromUnit?: boolean; device: Device; session: Session; onBack: () => void }) {
  const [metadata, setMetadata] = useState<ReadingChannels | null>(null)
  const [problem, setProblem] = useState<Problem | null>(null)
  const [attempt, setAttempt] = useState(0)
  const back = useRef<HTMLButtonElement>(null)
  useLayoutEffect(() => { back.current?.focus() }, [])

  useEffect(() => {
    const controller = new AbortController()
    api<ReadingChannels>(`/devices/${device.id}/reading-channels`, { signal: controller.signal })
      .then((value) => { if (!controller.signal.aborted) setMetadata(value) })
      .catch((error) => { if (!controller.signal.aborted) setProblem(error as Problem) })
    return () => controller.abort()
  }, [device.id, attempt])

  return <>
    <button ref={back} className="text-button readings-back" onClick={onBack}>{fromUnit ? '← К карточке прибора' : '← К реестру приборов'}</button>
    <div className="page-heading registry-heading">
      <div><p className="breadcrumbs">{fromUnit ? 'УУТЭ / Прибор / Показания' : 'Главная / Приборы / Показания'}</p><h1>Показания</h1>
        <p>{device.name} · № {device.serial ?? 'не указан'} · Equip {device.vzljotDeviceId}</p></div>
      <div className="reading-page-actions">
        <span className="phase-pill">Только чтение</span>
        {(metadata || problem) && <a className="text-button" href="#reading-exports">К экспорту ↓</a>}
      </div>
    </div>
    {problem && <div className="alert error" role="alert"><strong>Показания недоступны</strong>
      <p>{problem.detail || 'Не удалось связаться с сервером.'}</p>
      <button className="secondary" onClick={() => { setProblem(null); setAttempt((value) => value + 1) }}>Повторить</button></div>}
    {!metadata && !problem && <p role="status">Загружаем доступные каналы…</p>}
    {metadata && <ReadingsWorkspace metadata={metadata} session={session} />}
    {!metadata && problem && <div id="reading-exports"><ReadingExports query={null} deviceId={device.id} session={session} /></div>}
  </>
}

type Request = { query: ReadingQuery; cursor?: string }
type Result = { request: Request; page?: Page; problem?: Problem }

function initialQuery(metadata: ReadingChannels): ReadingQuery {
  return {
    deviceId: metadata.deviceId, end: metadata.availableEnd,
    start: new Date(Math.max(Date.parse(metadata.availableStart), Date.parse(metadata.availableEnd) - 7 * 86400_000)).toISOString(),
    channels: metadata.channels.map((channel) => channel.code), resolution: 'RAW_HOURLY',
  }
}

function ReadingsWorkspace({ metadata, session }: { metadata: ReadingChannels; session: Session }) {
  const [request, setRequest] = useState<Request>(() => ({ query: initialQuery(metadata) }))
  const [start, setStart] = useState(() => moscowInput(request.query.start))
  const [end, setEnd] = useState(() => moscowInput(request.query.end))
  const [channels, setChannels] = useState(request.query.channels)
  const [validation, setValidation] = useState('')
  const [result, setResult] = useState<Result | null>(null)
  const loading = result?.request !== request
  const page = loading ? undefined : result.page
  const warnings = page?.warnings.filter((warning) => warning.code !== 'SYNTHETIC_DATA') ?? []
  const problem = loading ? undefined : result.problem

  useEffect(() => {
    const controller = new AbortController()
    const params = new URLSearchParams({ start: request.query.start, end: request.query.end,
      channels: request.query.channels.join(','), resolution: request.query.resolution, limit: '200' })
    if (request.cursor) params.set('cursor', request.cursor)
    api<Page>(`/devices/${request.query.deviceId}/readings?${params}`, { signal: controller.signal })
      .then((value) => { if (!controller.signal.aborted) setResult({ request, page: value }) })
      .catch((error) => { if (!controller.signal.aborted) setResult({ request, problem: error as Problem }) })
    return () => controller.abort()
  }, [request])

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!channels.length) { setValidation('Выберите хотя бы один канал.'); return }
    try {
      const from = moscowInstant(start)
      const to = moscowInstant(end)
      if (from >= to) { setValidation('Начало периода должно быть раньше конца.'); return }
      setValidation('')
      setRequest({ query: { ...request.query, start: from, end: to, channels } })
    } catch { setValidation('Укажите начало и конец периода.'); }
  }

  function preset(days: number) {
    const to = metadata.availableEnd
    const from = new Date(Math.max(Date.parse(metadata.availableStart), Date.parse(to) - days * 86400_000)).toISOString()
    setStart(moscowInput(from)); setEnd(moscowInput(to))
    setValidation('')
    if (channels.length) setRequest({ query: { ...request.query, start: from, end: to, channels } })
    else setValidation('Выберите хотя бы один канал.')
  }

  return <>
    {metadata.warnings.map((warning) => <div className="banner warning-banner compact" role="status" key={warning.code}>
      <span className="banner-icon">!</span><div><strong>{metadata.source.kind === 'SYNTHETIC' ? 'Учебный источник' : 'Источник показаний'}</strong><p>{warning.message}</p></div></div>)}
    <section className="panel readings-controls" aria-label="Параметры показаний">
      <form onSubmit={submit}>
        <div className="reading-period">
          <div className="reading-presets"><button type="button" className="secondary" onClick={() => preset(7)}>7 дней</button>
            <button type="button" className="secondary" onClick={() => preset(31)}>31 день</button></div>
          <label>Начало, МСК<input type="datetime-local" required value={start} onChange={(event) => setStart(event.target.value)} /></label>
          <label>Конец, МСК (не включается)<input type="datetime-local" required value={end} onChange={(event) => setEnd(event.target.value)} /></label>
          <button className="primary" type="submit">Показать</button>
        </div>
        <fieldset className="reading-channels"><legend>Часовые каналы</legend>
          {metadata.channels.map((channel) => <label key={channel.code}>
            <input type="checkbox" checked={channels.includes(channel.code)} onChange={(event) => setChannels((current) =>
              event.target.checked ? [...current, channel.code] : current.filter((code) => code !== channel.code))} />
            <span>{channel.code} · {channel.name}, {channel.unit}</span></label>)}
        </fieldset>
        {validation && <p className="reading-validation" role="alert">{validation}</p>}
      </form>
      <div className="reading-source"><span>{metadata.source.kind === 'SYNTHETIC' ? 'Учебный набор сформирован' : 'Источник обновлён'}: {formatReadingTime(metadata.source.sourceUpdatedAt)} МСК</span>
        <details><summary>Сведения об источнике</summary><p>{metadata.source.table} · {metadata.source.mappingVersion}</p>
          <p>Доступный период: {formatReadingTime(metadata.availableStart)} — {formatReadingTime(metadata.availableEnd)} МСК (конец не включается).</p></details>
      </div>
    </section>
    {loading && <div className="panel reading-loading" role="status"><span className="spinner" aria-hidden="true" /> Загружаем показания…</div>}
    {problem && <div className="alert error" role="alert"><strong>Не удалось загрузить показания</strong><p>{problem.detail || 'Не удалось связаться с сервером.'}</p>
      {problem.code === 'READING_RANGE_REQUIRES_EXPORT'
        ? <button className="secondary" onClick={() => preset(31)}>Показать последние 31 день</button>
        : <button className="secondary" onClick={() => setRequest({ ...request })}>Повторить запрос</button>}
    </div>}
    {page && <>
      <div className="reading-result-heading"><h2>Показания за выбранный период</h2><p>{formatReadingTime(page.query.start)} — {formatReadingTime(page.query.end)} МСК · конец не включается</p>
        <p>На странице: {page.items.length} из {page.totalEstimate} часовых отметок. Графики показывают текущую страницу.</p></div>
      {warnings.length > 0 && <div className="reading-warning" role="status">
        <ul className="reading-warnings">
          {warnings.map((warning) => <li key={warning.code}>{warning.message}</li>)}
        </ul>
      </div>}
      {page.items.length > 0 ? <>
        <section className="reading-charts" aria-label="Графики каналов">
          {page.channels.map((channel) => <ChannelChart key={channel.code} channel={channel} rows={page.items} intervalSeconds={page.source.intervalSeconds} />)}
        </section>
        <section className="panel" aria-label="Таблица показаний"><div className="table-scroll reading-table-scroll">
          <table className="registry-table reading-table"><caption>Часовые показания. Время московское (UTC+3).</caption>
            <thead><tr><th scope="col">Время, МСК</th>{page.channels.map((channel) => <th key={channel.code} scope="col">{channel.code}, {channel.unit}</th>)}</tr></thead>
            <tbody>{page.items.map((row) => <tr key={row.timestamp}><th scope="row">{formatReadingTime(row.timestamp)}</th>
              {page.channels.map((channel) => {
                const value = row.values[channel.code]
                return <td key={channel.code} className={`reading-value ${value.quality.toLowerCase()}`}>
                  {numericLabel(value)}{(value.quality === 'DEVICE_FLAGGED' || value.quality === 'UNKNOWN') && <small>⚠ {qualityLabels[value.quality]}</small>}</td>
              })}</tr>)}</tbody></table>
        </div></section>
      </> : <div className="panel table-empty"><strong>Нет часовых отметок</strong><p>Выберите период, включающий хотя бы один полный час.</p></div>}
      <div className="reading-pagination">
        <button className="secondary" disabled={!request.cursor} onClick={() => setRequest({ query: request.query })}>К началу периода</button>
        <span>{page.items.length > 0 ? `${formatReadingTime(page.items[0].timestamp)} — ${formatReadingTime(page.items.at(-1)!.timestamp)} МСК` : 'Нет строк'}</span>
        <button className="secondary" disabled={!page.nextCursor} onClick={() => setRequest({ query: request.query, cursor: page.nextCursor! })}>Следующая страница →</button>
      </div>
    </>}
    <div id="reading-exports">
      <ReadingExports query={problem?.suggestedExport ?? request.query} deviceId={metadata.deviceId} session={session} />
    </div>
  </>
}

function ChannelChart({ channel, rows, intervalSeconds }: { channel: ReadingChannel; rows: ReadingRow[]; intervalSeconds: number }) {
  const present = rows.filter((row) => row.values[channel.code]?.value != null)
  const numbers = present.map((row) => row.values[channel.code].value!)
  const minimum = Math.min(...numbers)
  const maximum = Math.max(...numbers)
  const min = minimum === maximum ? minimum - 1 : minimum
  const max = minimum === maximum ? maximum + 1 : maximum
  const first = Date.parse(rows[0].timestamp)
  const last = Date.parse(rows.at(-1)!.timestamp)
  const x = (row: ReadingRow) => 55 + (Date.parse(row.timestamp) - first) / (last - first || 1) * 615
  const y = (row: ReadingRow) => 145 - (row.values[channel.code].value! - min) / (max - min) * 115
  const segments = chartSegments(rows, channel.code, intervalSeconds)

  return <figure className="panel reading-chart"><figcaption><strong>{channel.code} · {channel.name}</strong><span>{channel.unit}</span></figcaption>
    {present.length ? <svg viewBox="0 0 710 190" role="img" aria-label={`${channel.name}, ${channel.unit}. Разрывы обозначают отсутствие достоверных значений. Точные значения доступны в таблице.`}>
      <line x1="55" y1="30" x2="670" y2="30" className="chart-grid" /><line x1="55" y1="145" x2="670" y2="145" className="chart-grid" />
      <text x="45" y="34" textAnchor="end">{max.toFixed(1)}</text><text x="45" y="149" textAnchor="end">{min.toFixed(1)}</text>
      {segments.map((segment) => <polyline key={segment[0].timestamp} points={segment.map((row) => `${x(row)},${y(row)}`).join(' ')} fill="none" className="chart-line" />)}
      {present.map((row) => <circle key={row.timestamp} cx={x(row)} cy={y(row)} r={row.values[channel.code].quality === 'DEVICE_FLAGGED' ? 3.5 : 2}
        className={row.values[channel.code].quality === 'DEVICE_FLAGGED' ? 'chart-point flagged' : 'chart-point'}>
        <title>{formatReadingTime(row.timestamp)} МСК · {numericLabel(row.values[channel.code])} {channel.unit} · {qualityLabels[row.values[channel.code].quality]}</title></circle>)}
      <text x="55" y="175">{formatReadingTime(rows[0].timestamp)}</text><text x="670" y="175" textAnchor="end">{formatReadingTime(rows.at(-1)!.timestamp)} МСК</text>
    </svg> : <p className="reading-no-values">Числовых значений на этой странице нет.</p>}
    <p className="chart-legend">Разрывы: нет записи / значения. Янтарные точки: флаг качества. Нулевые значения сохранены.</p>
  </figure>
}

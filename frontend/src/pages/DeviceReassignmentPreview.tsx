import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { api, type UutePage } from '../api/client'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'
import { useInventoryPage } from './useInventoryPage'
import DeviceReassignmentConfirmation from './DeviceReassignmentConfirmation'
import DeviceReassignmentRecent from './DeviceReassignmentRecent'

type Preview = components['schemas']['DeviceReassignmentPreview']

const stateText: Record<Preview['state'], string> = {
  NO_CHANGE: 'Прибор уже имеет только выбранную привязку.',
  BLOCKED_BY_SCHEME: 'Удаление прежней привязки заблокировано связанной схемой.',
  SNAPSHOT_INCONSISTENT: 'Узел привязки и связанной схемы различаются. Проверьте снимок реестра.',
  SOURCE_REVIEW_REQUIRED: 'Перед переназначением требуется проверка зависимостей во Взлёт.',
  SOURCE_CHANGED: 'Привязки или назначение во Взлёт изменились. Обновите реестр.',
  SOURCE_INCONSISTENT: 'В источнике различаются узлы привязки и связанной схемы.',
  BLOCKED_BY_PARAMETER: 'Удаление прежней привязки заблокировано параметром схемы.',
  SOURCE_DEPENDENCIES_CHECKED: 'В источнике проверены зависимости для удаляемых привязок.',
}

export default function DeviceReassignmentPreview({ deviceId }: { deviceId: string }) {
  const heading = useId()
  const [search, setSearch] = useState('')
  const [query, setQuery] = useState('')
  const [destination, setDestination] = useState('')
  const [effective, setEffective] = useState('')
  const [reason, setReason] = useState('')
  const [preview, setPreview] = useState<Preview | null>(null)
  const [problem, setProblem] = useState('')
  const [working, setWorking] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [recentOpen, setRecentOpen] = useState(false)
  const [recentRevision, setRecentRevision] = useState(0)
  const busy = working || confirming
  const request = useRef<AbortController | null>(null)
  const filters = new URLSearchParams({ reviewState: 'REVIEWED', limit: '20' })
  if (query) filters.set('q', query)
  const results = useInventoryPage<UutePage>(`/uutes?${filters}`)

  useEffect(() => () => request.current?.abort(), [])

  function clearSelection() {
    setDestination('')
    setPreview(null)
    setProblem('')
  }

  function find(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    clearSelection()
    if (search.trim() === query) results.reset()
    else setQuery(search.trim())
  }

  async function prepare(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (request.current || confirming || !destination || !effective || !reason.trim()) return
    const requestedTime = new Date(effective)
    if (Number.isNaN(requestedTime.valueOf())) {
      setProblem('Укажите дату и время.')
      return
    }
    const controller = new AbortController()
    request.current = controller
    setWorking(true)
    setProblem('')
    setPreview(null)
    try {
      const data = await api<Preview>(`/devices/${encodeURIComponent(deviceId)}/reassignment-preview`, {
        method: 'POST',
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
        body: JSON.stringify({ destinationId: destination, effectiveAt: requestedTime.toISOString(), reason: reason.trim() }),
      })
      if (!controller.signal.aborted) setPreview(data)
    } catch (error) {
      if (!controller.signal.aborted) {
        setProblem(typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
          ? error.detail : 'Не удалось подготовить предварительный просмотр.')
      }
    } finally {
      request.current = null
      if (!controller.signal.aborted) setWorking(false)
    }
  }

  return <section className="device-reassignment-preview" aria-labelledby={heading}>
    <h3 id={heading}>Переназначение прибора</h3>
    <form onSubmit={find}>
      <label>Поиск проверенного УУТЭ
        <input value={search} maxLength={200} disabled={busy} onChange={event => setSearch(event.target.value)} />
      </label>
      <button type="submit" className="secondary" disabled={busy}>Найти УУТЭ</button>
    </form>
    {results.loading && <p role="status">Ищем проверенные УУТЭ…</p>}
    {results.error && <p className="alert error" role="alert">{results.error}{' '}
      <button type="button" className="secondary" disabled={busy} onClick={results.retry}>Повторить поиск</button></p>}
    {results.data?.items.length === 0 && <p>Проверенные УУТЭ не найдены.</p>}
    {(results.page > 1 || results.data?.nextCursor) && <nav className="reading-pagination" aria-label="Страницы проверенных УУТЭ">
      <button type="button" className="secondary" disabled={results.page === 1 || results.loading || busy}
        onClick={() => { clearSelection(); results.previous() }}>Предыдущая</button>
      <span>Страница {results.page}</span>
      <button type="button" className="secondary" disabled={!results.data?.nextCursor || busy}
        onClick={() => { clearSelection(); results.next() }}>Следующая</button>
    </nav>}
    <form onSubmit={event => void prepare(event)}>
      <fieldset disabled={busy || results.loading}>
        <label>УУТЭ назначения
          <select required value={destination} onChange={event => { setDestination(event.target.value); setPreview(null) }}>
            <option value="">Выберите УУТЭ</option>
            {results.data?.items.map(item => <option key={item.id} value={item.id}>
              {item.address ?? 'Адрес не указан'} · {item.nodeName} · Node {item.vzljotNodeId}
              {item.vzljotMeasureSchemeId != null && ` · MeasureScheme ${item.vzljotMeasureSchemeId}`}
            </option>)}
          </select>
        </label>
        <label>Действует с (местное время)
          <input required type="datetime-local" value={effective} onChange={event => { setEffective(event.target.value); setPreview(null) }} />
        </label>
        <label>Причина переназначения
          <input required maxLength={500} value={reason} onChange={event => { setReason(event.target.value); setPreview(null) }} />
        </label>
        <button type="submit" className="secondary" disabled={!destination || !effective || !reason.trim()}>
          Сформировать предварительный просмотр
        </button>
      </fieldset>
    </form>
    {working && <p role="status">Проверяем привязки по снимку реестра…</p>}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {preview && <div className="refresh-evidence">
      <p role="status">{stateText[preview.state]}</p>
      <p>Действует с {healthTime(preview.effectiveAt)} · Снимок прибора {healthTime(preview.deviceObservedAt)}</p>
      <p>Выбранный узел {preview.destination.nodeName} · Node {preview.destination.externalNodeId}
        {preview.destination.addressPath && ` · ${preview.destination.addressPath}`}.</p>
      <p>{preview.retainedAttachment
        ? `Сохраняемая привязка NodeEquip ${preview.retainedAttachment.externalLinkId}.`
        : 'Планируется новая привязка выбранного узла.'}</p>
      {preview.removedAttachments.length > 0 && <>
        <p>Прежние привязки к удалению</p>
        <ul>{preview.removedAttachments.map(link => <li key={link.id}>
          {link.nodeName} · Node {link.externalNodeId} · NodeEquip {link.externalLinkId}
        </li>)}</ul>
      </>}
      {preview.blockingSchemes.length > 0 && <>
        <p>Схемы, блокирующие переназначение</p>
        <ul>{preview.blockingSchemes.map(scheme => <li key={scheme.schemeId}>{scheme.name} · MeasureScheme {scheme.externalSchemeId}</li>)}</ul>
      </>}
      {preview.blockingSourceSchemeLinks.length > 0 && <p>Схемы во Взлёт ссылаются на NodeEquip {preview.blockingSourceSchemeLinks.map(link => link.externalLinkId).join(', ')}.</p>}
      {preview.blockingParameterLinks.length > 0 && <p>Параметры схем во Взлёт ссылаются на NodeEquip {preview.blockingParameterLinks.map(link => link.externalLinkId).join(', ')}.</p>}
      {preview.sourceCheckedAt && <p>Источник проверен {healthTime(preview.sourceCheckedAt)}.</p>}
      {preview.parameterEvidence === 'SOURCE_UNAVAILABLE' && <p>Сейчас недоступна проверка источника Взлёт.</p>}
      {preview.parameterEvidence === 'NOT_IN_SNAPSHOT' && <p>Для проверки параметров схем нужен источник Взлёт.</p>}
      {preview.confirmationAvailable && preview.previewSha256?.match(/^[0-9a-f]{64}$/)
        ? <DeviceReassignmentConfirmation key={preview.previewSha256} preview={preview}
          previewSha256={preview.previewSha256} onBusy={setConfirming}
          onConfirmed={() => setRecentRevision(value => value + 1)} />
        : <p>Применение переназначения отключено.</p>}
    </div>}
    <details onToggle={event => setRecentOpen(event.currentTarget.open)}>
      <summary>Мои команды переназначения</summary>
      {recentOpen && <DeviceReassignmentRecent key={recentRevision} deviceId={deviceId} />}
    </details>
  </section>
}

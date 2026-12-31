import { Fragment, FormEvent, lazy, Suspense, useRef, useState } from 'react'
import { api, type InventoryExportJob, type InventoryExportRequest, downloadDeviceList, downloadSelectedDeviceList, type Device, type DevicePage, type Uute, type UutePage, type Session, type SavedViewSettings } from '../api/client'
import { InventoryCreateIssue, type IssueScope } from './CreateIssue'
import { healthTime } from './integrationHealthModel'
import { DeviceHistory } from './DeviceHistory'
import { useInventoryDetail, useInventoryPage } from './useInventoryPage'
import { InventoryDetailStatus, InventoryNavigation } from './InventoryNavigation'
import { InventoryColumnWidths, InventoryLayoutControls, UuteColumnGroups } from './InventoryLayout'
import { defaultInventoryLayout, layoutFromSettings, visibleColumns, tableWidth } from './inventoryLayoutModel'
import { UuteIdentityHeaders, UuteIdentityCells, UuteReferenceCell } from './UuteColumns'
import { SavedViews } from './SavedViews'
import { useInventorySelection } from './useInventorySelection'
import { PageSelection, RecordSelection, SelectionReview } from './InventorySelection'
import { RegistryTable, type RegistryReturnContext, type RegistryTableHandle } from './RegistryTable'
import { InventoryInspector } from './InventoryInspector'
import { UuteFilters, DeviceFilters } from './RegistryFilters'
import { uuteFilters, emptyUuteFilters, emptyDeviceFilters, activeReferenceFilters, type DeviceReferenceFilters } from './registryFilterModel'
import { UuteOperationalProfile } from './UuteOperationalProfile'
import { IssueRollupBadge, IssueRollupStatus, RelatedIssues } from './IssueRollup'
import { useIssueRollups } from './useIssueRollups'
import { UuteHistory } from './UuteHistory'
import { MobileRegistry } from './MobileRegistry'
import { useNarrowRegistry } from './useNarrowRegistry'

const ReadingsPage = lazy(() => import('./ReadingsPage').then(module => ({ default: module.ReadingsPage })))
const DeviceReassignmentPreview = lazy(() => import('./DeviceReassignmentPreview'))

export function UuteRegistry({ initialDetailId, session, onOpenIssues }: { initialDetailId?: string; session?: Session; onOpenIssues?: (id: string) => void } = {}) {
  const interacted = useRef(!!initialDetailId)
  const narrow = useNarrowRegistry()
  const [showFullTable, setShowFullTable] = useState(false)
  const [layout, setLayout] = useState(defaultInventoryLayout)
  const [direction, setDirection] = useState<'asc' | 'desc'>('asc')
  const columns = visibleColumns('UUTES', layout)
  const [query, setQuery] = useState('')
  const [submittedQuery, setSubmittedQuery] = useState('')
  const [reviewState, setReviewState] = useState('')
  const [filtersOpen, setFiltersOpen] = useState(false)
  const [sort, setSort] = useState<NonNullable<SavedViewSettings['uuteSort']>>('address')
  const [references, setReferences] = useState(emptyUuteFilters)
  const [draftReferences, setDraftReferences] = useState(emptyUuteFilters)
  const params = new URLSearchParams({ limit: '50' })
  if (submittedQuery) params.set('q', submittedQuery)
  if (reviewState) params.set('reviewState', reviewState)
  const appliedFilters = Object.entries(activeReferenceFilters(references))
  appliedFilters.forEach(([key, value]) => params.set(key, value))
  const selectionScope = params.toString()
  if (sort !== 'address') params.set('sort', sort)
  if (direction === 'desc') params.set('direction', direction)
  const page = useInventoryPage<UutePage>(`/uutes?${params}`)
  const { data, loading } = page
  const issueRollups = useIssueRollups('UUTE', data?.items.map(item => item.id) ?? [])
  const selection = useInventorySelection(selectionScope)
  const detail = useInventoryDetail<Uute>('/uutes', initialDetailId)
  const selected = detail.data
  const table = useRef<RegistryTableHandle>(null)
  const returnContextRef = useRef<RegistryReturnContext | null>(null)
  function openDetail(id: string) {
    returnContextRef.current = null
    table.current?.capture()
    detail.select(id)
  }
  function closeDetail() {
    table.current?.restore({ afterDialog: !!selected })
    detail.close()
  }

  function search(event: FormEvent) {
    event.preventDefault()
    const nextQuery = query.trim()
    if (nextQuery === submittedQuery) return
    detail.close()
    setSubmittedQuery(nextQuery)
  }
  return (
    <div onClickCapture={() => { interacted.current = true }} onKeyDownCapture={() => { interacted.current = true }} onChangeCapture={() => { interacted.current = true }}>
      <div className="page-heading registry-heading">
        <div><h1>Адреса и УУТЭ</h1><p>Адреса, узлы учёта и привязанные приборы.</p></div>
        <span className="phase-pill">Только чтение</span>
      </div>
      <SourceWarnings warnings={data?.warnings.filter(warning => warning.code !== 'UUTE_INITIAL_IMPORT_PENDING')} />
      <InventoryDetailStatus {...detail} close={closeDetail} />
      <section className="panel registry-panel">
        <div className="registry-toolbar">
          <form className="registry-search" onSubmit={search}>
            <label><span className="sr-only">Поиск УУТЭ</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Адрес, договор или ID" /></label>
            <button className="primary" type="submit">Найти</button>
          </form>
          <label className="compact-label">Сопоставление
            <select value={reviewState} onChange={(event) => { detail.close(); setReviewState(event.target.value) }}>
              <option value="">Все</option><option value="REVIEWED">Проверено</option><option value="AMBIGUOUS">Неоднозначно</option>
            </select>
          </label>
          <label className="compact-label uute-sort">Сортировать УУТЭ по
            <select value={sort} onChange={event => { detail.close(); setSort(event.target.value as typeof sort) }}>
              <option value="address">Адресу</option><option value="zhes">ЖЭС</option><option value="rso">РСО</option>
              <option value="operationalState">Состоянию УУТЭ</option><option value="readiness">Готовности</option>
              <option value="communicationState">Состоянию связи</option><option value="openIssues">Числу открытых неисправностей</option>
            </select>
          </label>
          <label className="compact-label">{sort === 'address' ? 'Порядок адресов' : 'Порядок'}<select value={direction} onChange={event => { detail.close(); setDirection(event.target.value as 'asc' | 'desc') }}><option value="asc">По возрастанию</option><option value="desc">По убыванию</option></select></label>
          <span className="registry-count">Записей: {data?.totalEstimate ?? '—'}</span>
        </div>
        <details className="registry-tools" open={!narrow || undefined}>
          <summary>Настройки реестра</summary>
          <div className="registry-options">
            <details className="registry-disclosure">
              <summary>Личные представления</summary>
              <SavedViews canApplyDefault={() => !interacted.current} resourceType="UUTES" configuration={{
                ...layout, ...(sort !== 'address' ? { uuteSort: sort } : {}), ...(direction === 'desc' ? { direction } : {}),
                q: submittedQuery, ...activeReferenceFilters(references),
                ...(reviewState ? { reviewState: reviewState as 'REVIEWED' | 'AMBIGUOUS' } : {}),
              }} onApply={settings => {
                detail.close(); selection.clear(); page.reset()
                setLayout(layoutFromSettings(settings, 'UUTES')); setDirection(settings.direction ?? 'asc')
                setQuery(settings.q ?? ''); setSubmittedQuery(settings.q ?? ''); setReviewState(settings.reviewState ?? '')
                setSort(settings.uuteSort ?? 'address')
                const next = uuteFilters(settings)
                setReferences(next); setDraftReferences(next)
              }} />
            </details>
          <details className="registry-disclosure" onToggle={event => setFiltersOpen(event.currentTarget.open)}>
            <summary>Дополнительные фильтры{appliedFilters.length > 0 && <span className="number-chip" aria-label="Применено фильтров"> {appliedFilters.length}</span>}</summary>
            <UuteFilters expanded={filtersOpen} value={draftReferences} onChange={setDraftReferences}
              onApply={() => {
                detail.close()
                setReferences({ ...draftReferences, zhes: draftReferences.zhes.trim(), rso: draftReferences.rso.trim() })
              }}
              onReset={() => {
                detail.close(); selection.clear(); page.reset(); setQuery(''); setSubmittedQuery(''); setReviewState('')
                setReferences(emptyUuteFilters); setDraftReferences(emptyUuteFilters)
              }} />
          </details>
          <details className="registry-disclosure"><summary>Группы столбцов</summary><UuteColumnGroups value={layout} onChange={setLayout} /></details>
          <InventoryLayoutControls resource="UUTES" value={layout} onChange={setLayout} />
          </div>
        </details>
        {narrow && <div className="registry-mode"><button className="secondary registry-view-toggle" type="button" aria-pressed={showFullTable}
          onClick={() => setShowFullTable(value => !value)}>Полная таблица</button></div>}
        <SelectionReview selection={selection} visibleIds={data?.items.map(item => item.id) ?? []} onOpen={openDetail} />
        {narrow && !showFullTable ? <MobileRegistry label="Реестр УУТЭ" loading={loading} selection={selection} onOpen={openDetail} error={page.error} onRetry={page.retry}
          openLabel="Открыть карточку УУТЭ:"
          empty={<EmptyTable title={data?.warnings.some(warning => warning.code === 'UUTE_INITIAL_IMPORT_PENDING') ? 'Реестр УУТЭ ещё не заполнен' : undefined}
            text={data?.warnings.find(warning => warning.code === 'UUTE_INITIAL_IMPORT_PENDING')?.message ?? 'По заданным условиям УУТЭ не найдены.'} />}
          records={data?.items.map(uute => ({
            record: uuteChoice(uute),
            title: uute.address ?? 'Адрес не указан',
            displayTitle: uute.address ? trimCity(uute.address) : 'Адрес не указан',
            detail: <>{uute.schemeName ?? uute.nodeName}<ReviewBadge value={uute.reviewState} />
              {uute.operationalStateLabel && <small>Состояние · {uute.operationalStateLabel}</small>}
              {uute.readinessLabel && <small>Готовность · {uute.readinessLabel}</small>}
              {uute.communicationStateLabel && <small>Связь · {uute.communicationStateLabel}</small>}
            </>,
            rollup: <IssueRollupBadge rollup={issueRollups.items?.get(uute.id)} loading={issueRollups.loading}
              onOpen={onOpenIssues ? () => onOpenIssues(uute.id) : undefined} />,
          })) ?? []} />
          : <RegistryTable ref={table} returnContextRef={returnContextRef} label="Реестр УУТЭ" className="uute-table" density={layout.density} style={{ width: tableWidth('UUTES', layout) }} onOpen={openDetail} onToggle={id => { const item = data?.items.find(item => item.id === id); if (item) selection.toggle(uuteChoice(item)) }}><InventoryColumnWidths resource="UUTES" layout={layout} />
            <thead><tr><th className="selection-column"><PageSelection selection={selection} records={data?.items.map(uuteChoice) ?? []} loading={loading} /></th><UuteIdentityHeaders />{columns.map(([id, label, , group]) => <th key={id} data-group={group}>{label}</th>)}</tr></thead>
            <tbody>
              {loading && <LoadingRows columns={6 + columns.length} />}
              {!loading && data?.items.length === 0 && <tr><td colSpan={6 + columns.length}>{data.warnings.some(warning => warning.code === 'UUTE_INITIAL_IMPORT_PENDING')
                ? <EmptyTable title="Реестр УУТЭ ещё не заполнен" text={data.warnings.find(warning => warning.code === 'UUTE_INITIAL_IMPORT_PENDING')!.message} />
                : <EmptyTable text="По заданным условиям УУТЭ не найдены." />}</td></tr>}
              {!loading && data?.items.map((uute) => (
                <tr key={uute.id} data-record-id={uute.id} onClick={() => openDetail(uute.id)} data-selected={selection.items.has(uute.id)}>
                  <td data-column="selection" className="selection-column"><RecordSelection selection={selection} record={uuteChoice(uute)} /></td>
                  <UuteIdentityCells row={uute} onOpen={() => openDetail(uute.id)} issueRollup={issueRollups.items?.get(uute.id)} issuesLoading={issueRollups.loading} onOpenIssues={onOpenIssues ? () => onOpenIssues(uute.id) : undefined} />
                  {columns.map(([id]) => <UuteReferenceCell key={id} row={uute} column={id} issueRollup={issueRollups.items?.get(uute.id)} issuesLoading={issueRollups.loading} />)}
                </tr>
              ))}
            </tbody>
        </RegistryTable>}
        <IssueRollupStatus view={issueRollups} />
        <InventoryNavigation {...page} error={narrow && !showFullTable ? undefined : page.error} hasNext={!!data?.nextCursor} next={() => { detail.close(); page.next() }} previous={() => { detail.close(); page.previous() }} />
      </section>
      {selected && <UuteInspector key={selected.id} value={selected} warnings={data?.warnings} session={session} onProfileSaved={page.retry}
        onIssueSaved={references.issueState ? page.retry : issueRollups.retry} onClose={closeDetail} onOpenIssues={onOpenIssues ? () => onOpenIssues(selected.id) : undefined} />}
    </div>
  )
}

export function DeviceRegistry({ session, initialDetailId, onOpenIssues }: { session: Session; initialDetailId?: string; onOpenIssues?: (id: string) => void }) {
  const interacted = useRef(!!initialDetailId)
  const narrow = useNarrowRegistry()
  const [showFullTable, setShowFullTable] = useState(false)
  const [layout, setLayout] = useState(defaultInventoryLayout)
  const [direction, setDirection] = useState<'asc' | 'desc'>('asc')
  const columns = visibleColumns('DEVICES', layout)
  const [readingDevice, setReadingDevice] = useState<Device | null>(null)
  const [query, setQuery] = useState('')
  const [submittedQuery, setSubmittedQuery] = useState('')
  const [attachmentFilter, setAttachmentFilter] = useState('')
  const [references, setReferences] = useState(emptyDeviceFilters)
  const [draftReferences, setDraftReferences] = useState(emptyDeviceFilters)
  const [exportBusy, setExportBusy] = useState(false)
  const [exportError, setExportError] = useState('')
  const [queuedJob, setQueuedJob] = useState<InventoryExportJob | null>(null)
  const queueKey = useRef<{ request: string; key: string } | null>(null)
  const params = new URLSearchParams({ limit: '50' })
  if (submittedQuery) params.set('q', submittedQuery)
  if (attachmentFilter === 'true' || attachmentFilter === 'false') params.set('attached', attachmentFilter)
  else if (attachmentFilter) params.set('attachmentState', attachmentFilter)
  Object.entries(activeReferenceFilters(references)).forEach(([key, value]) => params.set(key, value))
  const selectionScope = params.toString()
  if (direction === 'desc') params.set('direction', direction)
  const page = useInventoryPage<DevicePage>(`/devices?${params}`)
  const { data, loading } = page
  const issueRollups = useIssueRollups('DEVICE', data?.items.map(item => item.id) ?? [])
  const selection = useInventorySelection(selectionScope)
  const detail = useInventoryDetail<Device>('/devices', initialDetailId)
  const selected = detail.data
  const [creating, setCreating] = useState(false)
  const [createdNumber, setCreatedNumber] = useState<number>()
  const issueUnit = session.permissions.includes('issues.edit') && selected?.active && selected.id === detail.id && selected.currentAttachments.length === 1
    ? selected.currentAttachments[0].uuteId : null
  const table = useRef<RegistryTableHandle>(null)
  const returnContextRef = useRef<RegistryReturnContext | null>(null)
  const mobileReturn = useRef<{ scrollTop: number; trigger: HTMLElement | null } | null>(null)

  function openDetail(id: string) {
    mobileReturn.current = narrow && !showFullTable ? {
      scrollTop: window.scrollY,
      trigger: document.activeElement instanceof HTMLElement ? document.activeElement : null,
    } : null
    returnContextRef.current = null
    table.current?.capture()
    detail.select(id)
  }

  function closeReadings() {
    const captured = mobileReturn.current
    mobileReturn.current = null
    table.current?.restore()
    setReadingDevice(null)
    if (captured && narrow && !showFullTable) {
      requestAnimationFrame(() => {
        window.scrollTo({ top: captured.scrollTop })
        if (captured.trigger?.isConnected) captured.trigger.focus({ preventScroll: true })
      })
    }
  }

  function closeDetail() {
    table.current?.restore({ afterDialog: !!selected })
    setCreatedNumber(undefined)
    detail.close()
  }

  function search(event: FormEvent) {
    event.preventDefault()
    const nextQuery = query.trim()
    if (nextQuery === submittedQuery) return
    detail.close()
    setSubmittedQuery(nextQuery)
  }

  async function exportDevices() {
    const filters = new URLSearchParams(params)
    filters.delete('limit')
    setExportBusy(true)
    setExportError('')
    try { await downloadDeviceList(filters) }
    catch (failure) { setExportError((failure as { detail?: string }).detail ?? 'Не удалось скачать реестр приборов.') }
    finally { setExportBusy(false) }
  }

  async function queueDevices(selectedOnly: boolean) {
    const request: InventoryExportRequest = selectedOnly
      ? { mode: 'SELECTED', deviceIds: Array.from(selection.items.keys()).sort() }
      : { mode: 'FILTERED', q: submittedQuery || undefined, type: references.type || undefined,
          attached: attachmentFilter === 'true' ? true : attachmentFilter === 'false' ? false : undefined,
          attachmentState: attachmentFilter === 'SINGLE' || attachmentFilter === 'MULTIPLE' ? attachmentFilter : undefined,
          sort: 'name', direction,
          verificationFrom: references.verificationFrom || undefined, verificationTo: references.verificationTo || undefined,
          verificationState: (references.verificationState || undefined) as InventoryExportRequest['verificationState'] }
    const encoded = JSON.stringify(request)
    if (queueKey.current?.request !== encoded) queueKey.current = { request: encoded, key: crypto.randomUUID() }
    setExportBusy(true); setExportError(''); setQueuedJob(null)
    try {
      const job = await api<InventoryExportJob>('/inventory-export-jobs', {
        method: 'POST', headers: { 'Idempotency-Key': queueKey.current.key }, body: encoded,
      })
      queueKey.current = null; setQueuedJob(job)
    } catch (failure) { setExportError((failure as { detail?: string }).detail ?? 'Не удалось поставить экспорт в очередь.') }
    finally { setExportBusy(false) }
  }

  async function exportSelectedDevices() {
    setExportBusy(true)
    setExportError('')
    try { await downloadSelectedDeviceList(Array.from(selection.items.keys())) }
    catch (failure) { setExportError((failure as { detail?: string }).detail ?? 'Не удалось скачать выбранные приборы.') }
    finally { setExportBusy(false) }
  }

  return (
    <>
    {readingDevice && <Suspense fallback={<p role="status">Загружаем показания…</p>}>
      <ReadingsPage key={readingDevice.id} device={readingDevice} session={session} onBack={closeReadings} />
    </Suspense>}
    <div hidden={!!readingDevice} onClickCapture={() => { interacted.current = true }} onKeyDownCapture={() => { interacted.current = true }} onChangeCapture={() => { interacted.current = true }}>
      <div className="page-heading registry-heading"><div><h1>Приборы</h1><p>Оборудование, размещение и сроки поверки.</p></div><span className="phase-pill">Только чтение</span></div>
      <SourceWarnings warnings={data?.warnings} />
      <InventoryDetailStatus {...detail} close={closeDetail} />
      <section className="panel registry-panel">
        <div className="registry-toolbar">
          <form className="registry-search" onSubmit={search}>
            <label><span className="sr-only">Поиск прибора</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Название или номер" /></label>
            <button className="primary" type="submit">Найти</button>
          </form>
          <label className="compact-label">Размещение<select value={attachmentFilter} onChange={(event) => { detail.close(); setAttachmentFilter(event.target.value) }}><option value="">Все</option><option value="true">Привязан</option><option value="false">Не привязан</option><option value="SINGLE">Одна привязка</option><option value="MULTIPLE">Конфликт размещения</option></select></label>
          <label className="compact-label">Порядок названий<select value={direction} onChange={event => { detail.close(); setDirection(event.target.value as 'asc' | 'desc') }}><option value="asc">По возрастанию</option><option value="desc">По убыванию</option></select></label>
          <span className="registry-count">Приборов: {data?.totalEstimate ?? '—'}</span>
        </div>
        <details className="registry-export" open={!narrow || undefined}>
          <summary>Экспорт XLSX</summary>
          <div className="registry-export-actions">
            <button className="secondary" type="button" disabled={exportBusy} onClick={exportDevices}>{exportBusy ? 'Подготовка XLSX…' : 'Скачать XLSX'}</button>
            {selection.items.size > 0 && <button className="secondary" type="button" disabled={exportBusy} onClick={exportSelectedDevices}>Скачать выбранные XLSX ({selection.items.size})</button>}
            <button className="secondary" type="button" disabled={exportBusy} onClick={() => queueDevices(false)}>Фоновый XLSX</button>
            {selection.items.size > 0 && <button className="secondary" type="button" disabled={exportBusy} onClick={() => queueDevices(true)}>Выбранные в очередь XLSX ({selection.items.size})</button>}
          </div>
        </details>
        {exportError && <p role="alert">{exportError}</p>}
        {queuedJob && <p role="status">Экспорт поставлен в очередь · {queuedJob.progressTotal} приборов. Результат — в «Фоновых заданиях», тип «Реестр приборов». Снимок сохранён; дальнейшие обновления реестра не изменят файл.</p>}
        <details className="registry-tools" open={!narrow || undefined}>
          <summary>Настройки реестра</summary>
          <div className="registry-options">
            <details className="registry-disclosure">
              <summary>Личные представления</summary>
              <SavedViews canApplyDefault={() => !interacted.current} resourceType="DEVICES" configuration={{ ...layout, ...(direction === 'desc' ? { direction } : {}), q: submittedQuery, ...activeReferenceFilters(references), ...attachmentSettings(attachmentFilter) }} onApply={settings => {
              setLayout(layoutFromSettings(settings)); setDirection(settings.direction ?? 'asc'); detail.close(); selection.clear(); page.reset(); setQuery(settings.q ?? ''); setSubmittedQuery(settings.q ?? ''); setAttachmentFilter(settings.attachmentState === 'UNATTACHED' ? 'false' : settings.attachmentState ?? (settings.attached == null ? '' : String(settings.attached))); const next: DeviceReferenceFilters = { type: settings.type ?? '', verificationFrom: settings.verificationFrom ?? '', verificationTo: settings.verificationTo ?? '', verificationState: settings.verificationState ?? '' }; setReferences(next); setDraftReferences(next)
              }} />
            </details>
          <details className="registry-disclosure"><summary>Дополнительные фильтры</summary><DeviceFilters value={draftReferences} onChange={setDraftReferences} onApply={() => { detail.close(); setReferences({ ...draftReferences, type: draftReferences.type.trim() }) }} onReset={() => { detail.close(); selection.clear(); page.reset(); setQuery(''); setSubmittedQuery(''); setAttachmentFilter(''); setReferences(emptyDeviceFilters); setDraftReferences(emptyDeviceFilters) }} /></details>
          <InventoryLayoutControls resource="DEVICES" value={layout} onChange={setLayout} />
          </div>
        </details>
        {narrow && <div className="registry-mode"><button className="secondary registry-view-toggle" type="button" aria-pressed={showFullTable}
          onClick={() => setShowFullTable(value => !value)}>Полная таблица</button></div>}
        <SelectionReview selection={selection} visibleIds={data?.items.map(item => item.id) ?? []} onOpen={openDetail} />
        {narrow && !showFullTable ? <MobileRegistry label="Реестр приборов" loading={loading} selection={selection} onOpen={openDetail} error={page.error} onRetry={page.retry}
          openLabel="Открыть карточку прибора:" empty={<EmptyTable text="Приборы не найдены." />}
          records={data?.items.map(device => ({
            record: deviceChoice(device),
            title: device.name,
            detail: <>
              <span>№ {device.serial ?? 'не указан'}</span>
              {device.attachmentCount > 1 ? <span className="review-badge ambiguous">Конфликт размещения · {device.attachmentCount} привязки</span>
                : <span>{device.primaryAddress ? trimCity(device.primaryAddress) : 'Не привязан'}</span>}
            </>,
            rollup: <IssueRollupBadge rollup={issueRollups.items?.get(device.id)} loading={issueRollups.loading}
              onOpen={onOpenIssues ? () => onOpenIssues(device.id) : undefined} />,
          })) ?? []} />
          : <RegistryTable ref={table} returnContextRef={returnContextRef} label="Реестр приборов" className="device-table" density={layout.density} style={{ width: tableWidth('DEVICES', layout) }} onOpen={openDetail} onToggle={id => { const item = data?.items.find(item => item.id === id); if (item) selection.toggle(deviceChoice(item)) }}><InventoryColumnWidths resource="DEVICES" layout={layout} /><thead><tr><th className="selection-column"><PageSelection selection={selection} records={data?.items.map(deviceChoice) ?? []} loading={loading} /></th><th className="identity-column">Прибор</th>{columns.map(([id, label]) => <th key={id}>{label}</th>)}</tr></thead><tbody>
          {loading && <LoadingRows columns={2 + columns.length} />}
          {!loading && data?.items.length === 0 && <tr><td colSpan={2 + columns.length}><EmptyTable text="Приборы не найдены." /></td></tr>}
          {!loading && data?.items.map((device) => <tr key={device.id} data-record-id={device.id} onClick={() => openDetail(device.id)} data-selected={selection.items.has(device.id)}><td data-column="selection" className="selection-column"><RecordSelection selection={selection} record={deviceChoice(device)} /></td><td data-column="identity" className="identity-column"><button className="registry-open" onClick={(event) => { event.stopPropagation(); openDetail(device.id) }} aria-label={`Открыть карточку прибора: ${device.name}`}>{device.name}</button><small>Equip {device.vzljotDeviceId}</small><IssueRollupBadge rollup={issueRollups.items?.get(device.id)} loading={issueRollups.loading} onOpen={onOpenIssues ? () => onOpenIssues(device.id) : undefined} /></td>{columns.map(([id]) => <Fragment key={id}>{{serial: (<td data-column="serial">{device.serial ?? '—'}</td>),type: (<td data-column="type"><strong>{device.type ?? '—'}</strong><small>{device.modification}</small></td>),address: (<td data-column="address">{device.attachmentCount > 1 ? <span className="review-badge ambiguous">Конфликт размещения · {device.attachmentCount} привязки</span> : device.primaryAddress ? trimCity(device.primaryAddress) : <span className="muted">Не привязан</span>}</td>),verification: (<td data-column="verification">{formatDate(device.nextVerificationDate)}</td>),attachmentCount: (<td data-column="attachmentCount"><span className={`number-chip ${device.attachmentCount > 1 ? 'warning' : ''}`}>{device.attachmentCount}</span></td>)}[id]}</Fragment>)}</tr>)}
        </tbody></RegistryTable>}
        <IssueRollupStatus view={issueRollups} />
        <InventoryNavigation {...page} error={narrow && !showFullTable ? undefined : page.error} hasNext={!!data?.nextCursor} next={() => { detail.close(); page.next() }} previous={() => { detail.close(); page.previous() }} />
      </section>
      {selected && !readingDevice && <DeviceInspector warnings={data?.warnings} canReassign={session.permissions.includes('device.reassign')} value={selected}
        onOpenIssues={onOpenIssues ? () => onOpenIssues(selected.id) : undefined} onClose={closeDetail}
        onCreate={issueUnit ? () => setCreating(true) : undefined} createdNumber={createdNumber}
        onReadings={() => { setCreatedNumber(undefined); detail.close(); setReadingDevice(selected) }} />}
      {creating && selected && issueUnit && <InventoryCreateIssue session={session} scope={{ uuteId: issueUnit, deviceId: selected.id }}
        onClose={() => setCreating(false)}
        onSaved={issue => { setCreating(false); setCreatedNumber(issue.number); issueRollups.retry() }} />}
    </div>
    </>
  )
}

function SourceWarnings({ warnings }: { warnings?: UutePage['warnings'] }) {
  if (!warnings?.length) return null
  return <div className="banner warning-banner registry-source" role="status">
    <span className="banner-icon" aria-hidden="true">!</span>
    <div>
      <strong>Сохранённый снимок</strong>
      {warnings.map(warning => <p key={warning.code}>{warning.message}</p>)}
    </div>
  </div>
}

function ReviewBadge({ value }: { value: string }) {
  return <span className={`review-badge ${value === 'REVIEWED' ? 'reviewed' : 'ambiguous'}`}><span>{value === 'REVIEWED' ? '✓' : '?'}</span>{value === 'REVIEWED' ? 'Проверено' : 'Неоднозначно'}</span>
}

function UuteInspector({ value, onClose, session, onProfileSaved, onOpenIssues, onIssueSaved, warnings }: {
  warnings?: UutePage['warnings']
  value: Uute; session?: Session; onClose: () => void; onProfileSaved: () => void; onOpenIssues?: () => void; onIssueSaved: () => void
}) {
  const device = useInventoryDetail<Device>('/devices')
  const linked = device.data?.id === device.id ? device.data : null
  const [readings, setReadings] = useState(false)
  const [creating, setCreating] = useState<IssueScope | null>(null)
  const [created, setCreated] = useState<{ number: number; deviceId?: string | null } | null>(null)
  const canCreate = value.reviewState === 'REVIEWED' && session?.permissions.includes('issues.edit')
  const canEdit = session?.permissions.includes('operations.edit') ?? false
  const [dirty, setDirty] = useState(false)
  const [historyRevision, setHistoryRevision] = useState(0)
  function close() { if (!dirty || window.confirm('Закрыть карточку? Несохранённый черновик операционного профиля будет потерян.')) onClose() }
  return <>
    <InventoryInspector label="Карточка УУТЭ" onClose={close}>
      <div className="inspector-header"><div><p className="eyebrow dark">КАРТОЧКА УУТЭ</p><h2>{trimCity(value.node.addressPath)}</h2></div><button data-inspector-close className="close-button" onClick={close} aria-label="Закрыть">×</button></div>
      <div className="inspector-body">
        <ReviewBadge value={value.reviewState} />
        <SourceWarnings warnings={warnings?.filter(warning => warning.code !== 'UUTE_INITIAL_IMPORT_PENDING')} />
        <p className="muted">Данные УУТЭ во Взлёте · {healthTime(value.sourceUpdatedAt)}</p>
        <section><h3>Защищённая идентичность</h3><dl><div><dt>Узел Vzljot</dt><dd>{value.node.name} · Node {value.node.vzljotNodeId}</dd></div><div><dt>Схема измерения</dt><dd>{value.meteringScheme ? `${value.meteringScheme.name} · MeasureScheme ${value.meteringScheme.vzljotMeasureSchemeId}` : 'Не указана'}</dd></div><div><dt>Адрес Vzljot</dt><dd>Address {value.node.vzljotAddressId}</dd></div></dl></section>
        <section><h3>Данные реестра</h3><dl><div><dt>Договор</dt><dd>{value.reference.contractNumber ?? '—'}</dd></div><div><dt>ЖЭС / РСО</dt><dd>{value.reference.zhes ?? '—'} / {value.reference.rso ?? '—'}</dd></div><div><dt>Исходная строка</dt><dd>{value.reference.sourceSheetName} · {value.reference.sourceRowNumber ?? '—'}</dd></div></dl></section>
        <UuteOperationalProfile key={value.id} uuteId={value.id} canEdit={canEdit} onSaved={() => { setHistoryRevision(revision => revision + 1); onProfileSaved() }} onDirtyChange={setDirty} />
        <section>
          <h3>Текущие приборы · {value.devices.length}</h3>
          {value.devices.map(item => <div className="device-line" key={item.id}>
            <div><button type="button" className="text-button" aria-label={`Открыть карточку прибора: ${item.name}`}
              onClick={() => device.select(item.id)}>{item.name}</button><small>{item.serial ?? 'Без серийного номера'}</small></div>
            <span>Equip {item.vzljotDeviceId}</span>
          </div>)}
          <InventoryDetailStatus {...device} error={device.data && !linked ? 'Ответ не соответствует выбранному прибору.' : device.error} />
        </section>
        {canCreate && <button className="primary" onClick={() => setCreating({ uuteId: value.id })}>Создать неисправность</button>}
        {created && <p role="status">Создана неисправность INC-{created.number}</p>}
        <RelatedIssues key={created?.number} entityType="UUTE" id={value.id} onOpen={onOpenIssues ? () => { if (!dirty || window.confirm('Открыть неисправности? Несохранённый черновик операционного профиля будет потерян.')) onOpenIssues() } : undefined} />
        <UuteHistory key={`${value.id}:${historyRevision}`} uuteId={value.id} />
      </div>
    </InventoryInspector>
    {linked && session && <DeviceInspector key={linked.id} value={linked} warnings={warnings?.filter(warning => warning.code === 'LIVE_SOURCE_DISABLED')} canReassign={false} onClose={device.close}
      onReadings={() => setReadings(true)}
      onCreate={canCreate && linked.active ? () => setCreating({ uuteId: value.id, deviceId: linked.id }) : undefined}
      createdNumber={created?.deviceId === linked.id ? created.number : undefined} />}
    {readings && linked && session && <InventoryInspector label="Показания прибора" wide onClose={() => setReadings(false)}>
      <Suspense fallback={<p role="status">Загружаем показания…</p>}>
        <ReadingsPage device={linked} session={session} fromUnit onBack={() => setReadings(false)} />
      </Suspense>
    </InventoryInspector>}
    {creating && session && canCreate && <InventoryCreateIssue session={session} scope={creating}
      onClose={() => setCreating(null)}
      onSaved={issue => {
        setCreating(null)
        setCreated({ number: issue.number, deviceId: issue.deviceId })
        setHistoryRevision(revision => revision + 1)
        onIssueSaved()
      }} />}
  </>
}

function DeviceInspector({ value, onClose, onReadings, onOpenIssues, canReassign, onCreate, createdNumber, warnings }: {
  warnings?: DevicePage['warnings']
  onCreate?: () => void; createdNumber?: number
  value: Device; onClose: () => void; onReadings: () => void; onOpenIssues?: () => void; canReassign: boolean
}) {
  const [reassignmentOpen, setReassignmentOpen] = useState(false)
  return <InventoryInspector label="Карточка прибора" onClose={onClose}><div className="inspector-header"><div><p className="eyebrow dark">КАРТОЧКА ПРИБОРА</p><h2>{value.name}</h2><small>Equip {value.vzljotDeviceId}</small></div><button data-inspector-close className="close-button" onClick={onClose} aria-label="Закрыть">×</button></div><div className="inspector-body">
    <SourceWarnings warnings={warnings} />
    <p className="muted">Последнее наблюдение прибора · {healthTime(value.observedAt)}</p>
    <button className="primary readings-open" onClick={onReadings}>Показания · график и таблица →</button>
    {value.currentAttachments.length > 1 && <div className="multi-warning"><strong>Несколько текущих привязок</strong><p>Обнаружены лишние привязки: у прибора должно быть одно текущее размещение. Требуется выбрать правильное размещение и проверить безопасное удаление прежних связей. Автоматическое исправление не выполняется.</p></div>}
    <section><h3>Паспортные данные</h3><dl><div><dt>Серийный номер</dt><dd>{value.serial ?? '—'}</dd></div><div><dt>Тип</dt><dd>{value.type ?? '—'} {value.vzljotTypeId ? `· ${value.vzljotTypeId}` : ''}</dd></div><div><dt>Модификация</dt><dd>{value.modification ?? '—'}</dd></div><div><dt>Последняя поверка</dt><dd>{formatDate(value.lastVerificationDate)}</dd></div><div><dt>Следующая поверка</dt><dd>{formatDate(value.nextVerificationDate)}</dd></div></dl></section>
    <section><h3>Текущие привязки · {value.currentAttachments.length}</h3>{value.currentAttachments.length === 0 && <p className="muted">Прибор не привязан.</p>}{value.currentAttachments.map((location) => <div className="location-card" key={location.nodeEquipId}><strong>{location.addressPath ? trimCity(location.addressPath) : 'Адрес не указан'}</strong><span>{location.nodeName} · Node {location.vzljotNodeId}</span><small>NodeEquip {location.vzljotNodeEquipId}</small><small>Последнее наблюдение привязки · {healthTime(location.observedAt)}</small></div>)}</section>
    {onCreate && <button className="primary" onClick={onCreate}>Создать неисправность</button>}
    {createdNumber && <p role="status">Создана неисправность INC-{createdNumber}</p>}
    <RelatedIssues key={createdNumber} entityType="DEVICE" id={value.id} onOpen={onOpenIssues} />
    <DeviceHistory key={value.id} deviceId={value.id} />
    {canReassign && value.active && <details onToggle={event => setReassignmentOpen(event.currentTarget.open)}>
      <summary>Предпросмотр переназначения</summary>
      {reassignmentOpen && <Suspense fallback={<p>Загружаем предпросмотр…</p>}>
        <DeviceReassignmentPreview key={value.id} deviceId={value.id} />
      </Suspense>}
    </details>}
  </div></InventoryInspector>
}

function LoadingRows({ columns }: { columns: number }) { return <>{[0, 1, 2].map((row) => <tr className="loading-row" key={row}>{Array.from({ length: columns }, (_, column) => <td key={column}><span /></td>)}</tr>)}</> }
function EmptyTable({ text, title = 'Нет данных' }: { text: string; title?: string }) { return <div className="table-empty"><strong>{title}</strong><p>{text}</p></div> }
function trimCity(value?: string | null) { return value?.replace(/^Санкт-Петербург\s*\/\s*/, '') ?? 'Адрес не указан' }
function formatDate(value?: string | null) { return value ? new Intl.DateTimeFormat('ru-RU', { timeZone: 'UTC' }).format(new Date(`${value}T00:00:00Z`)) : '—' }

function deviceChoice(device: DevicePage['items'][number]) {
  return { id: device.id, label: `${device.name} · Equip ${device.vzljotDeviceId}` }
}
function uuteChoice(uute: UutePage['items'][number]) {
  return { id: uute.id, label: `${uute.address ?? 'Адрес не указан'} · Node ${uute.vzljotNodeId} · MeasureScheme ${uute.vzljotMeasureSchemeId ?? '—'}` }
}

function attachmentSettings(value: string): Pick<SavedViewSettings, 'attached' | 'attachmentState'> {
  if (value === 'SINGLE' || value === 'MULTIPLE') return { attachmentState: value }
  return value ? { attached: value === 'true' } : {}
}

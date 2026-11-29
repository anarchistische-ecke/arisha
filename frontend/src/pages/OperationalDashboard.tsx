import { useCallback, useEffect, useState } from 'react'
import { api, type OperationalDelivery, type OperationalHistory, type OperationalMetric, type OperationalSnapshot } from '../api/client'
import { useInventoryPage } from './useInventoryPage'
import { healthTime } from './integrationHealthModel'

const reasons: Record<string, string> = {
  INVENTORY_OWNER_CONFLICT: 'Конфликт владельца реестра', INVENTORY_ACTIVATION_CONFLICT: 'Конфликт активации реестра',
  INVENTORY_EPOCH_MISMATCH: 'Устаревшая публикация реестра', INVENTORY_NEVER_REFRESHED: 'Нет публикации реестра',
  INVENTORY_CLOCK_INVALID: 'Некорректное время реестра', INVENTORY_FAILED: 'Ошибка обновления реестра',
  INVENTORY_SNAPSHOT_INVALID: 'Снимок реестра не прошёл проверку', INVENTORY_STALE: 'Обновление реестра задерживается',
  INVENTORY_DIAGNOSTICS_UNAVAILABLE: 'Диагностика реестра недоступна', EXPORT_WORKER_STALE: 'Формирование экспорта прервано',
  EXPORT_QUEUE_STALE: 'Очередь экспорта задерживается', HTTP_SERVER_ERRORS: 'Новые ошибки сервера',
}
const stateLabels = { OK: 'Проверки в норме', WARNING: 'Требуется внимание', UNKNOWN: 'Состояние неизвестно' }
const deliveryLabels: Record<OperationalDelivery['destination'], string> = {
  DISABLED: 'Доставка отключена. Реальный получатель не настроен.',
  SIMULATED: 'Учебный получатель. Внешняя доставка не настроена.',
  WEBHOOK: 'Настроена отправка на внешний HTTPS-получатель.',
}
function metric(value: OperationalMetric | undefined, divisor = 1, suffix = '') {
  return value?.available && value.value != null ? `${(value.value / divisor).toLocaleString('ru-RU', { maximumFractionDigits: 1 })}${suffix}` : 'Нет данных'
}
export function OperationalDashboard() {
  const current = useOperationalRead<OperationalSnapshot>('/administration/operations/current')
  const history = useInventoryPage<OperationalHistory>('/administration/operations/history?limit=30')
  const delivery = useOperationalRead<OperationalDelivery>('/administration/operations/alerts')
  const loading = current.loading || history.loading || delivery.loading
  const refreshCurrent = current.retry, refreshHistory = history.retry, refreshDelivery = delivery.retry
  useEffect(() => {
    if (loading) return
    const timer = setTimeout(() => { refreshCurrent(); refreshHistory(); refreshDelivery() }, 30000)
    return () => clearTimeout(timer)
  }, [loading, current.data, current.error, history.data, history.error, delivery.data, delivery.error, refreshCurrent, refreshHistory, refreshDelivery])
  const snapshot = current.data
  return <section className="panel admin-panel operational-monitoring" aria-label="Операционный мониторинг">
    <div className="panel-heading"><div><p className="eyebrow dark">ЭКСПЛУАТАЦИЯ</p><h2>Операционный мониторинг</h2></div>
      <button className="secondary" disabled={current.loading || history.loading || delivery.loading} onClick={() => { current.retry(); history.retry(); delivery.retry() }}>Обновить мониторинг</button></div>
    <p>Проверки приложения, реестра и фоновых заданий. Обновление каждые 30 секунд; история сохраняется раз в минуту.</p>
    {current.loading && <p role="status">Получаем показатели…</p>}
    {current.error && <p role="alert">Состояние неизвестно: {current.error}</p>}
    {snapshot && <>
      <p role="status">{current.error ? 'Последние сведения' : stateLabels[snapshot.state]} · {healthTime(snapshot.sampledAt)}</p>
      {!!snapshot.reasonCodes.length && <ul>{snapshot.reasonCodes.map(code => <li key={code}>{reasons[code] ?? 'Неизвестная проверка'}</li>)}</ul>}
      <dl className="health-facts">
        <div><dt>HTTP-запросов с запуска</dt><dd>{metric(snapshot.http.requests)}</dd></div>
        <div><dt>Ошибок HTTP 5xx с запуска</dt><dd>{metric(snapshot.http.serverErrors)}</dd></div>
        <div><dt>Среднее время HTTP</dt><dd>{metric(snapshot.http.meanDurationMs, 1, ' мс')}</dd></div>
        <div><dt>Максимум времени HTTP в окне метрики</dt><dd>{metric(snapshot.http.maxDurationMs, 1, ' мс')}</dd></div>
        <div><dt>Память JVM</dt><dd>{metric(snapshot.jvm.heapUsedBytes, 1024 * 1024, ' МиБ')} / {metric(snapshot.jvm.heapMaxBytes, 1024 * 1024, ' МиБ')}</dd></div>
        <div><dt>Потоков JVM</dt><dd>{metric(snapshot.jvm.liveThreads)}</dd></div>
        <div><dt>Загрузка CPU процесса</dt><dd>{metric(snapshot.jvm.cpuUsage, 0.01, '%')}</dd></div>
        <div><dt>Реестров с владельцем FULL</dt><dd>{metric(snapshot.inventory.fullOwners)}</dd></div>
        <div><dt>Реестров на паузе</dt><dd>{metric(snapshot.inventory.paused)}</dd></div>
        <div><dt>Внутренних событий в outbox</dt><dd>{snapshot.outboxPending}</dd></div>
      </dl>
      <div className="table-scroll"><table className="registry-table reading-table" aria-label="Состояние очередей экспорта"><thead><tr><th>Экспорт</th><th>В очереди</th><th>Формируются</th><th>Ошибок за сутки</th><th>Прерванных исполнителей</th></tr></thead>
        <tbody>{Object.entries(snapshot.jobs).map(([kind, queue]) => <tr key={kind}><th>{kind === 'readings' ? 'Показания' : 'Реестр приборов'}</th><td>{queue.queued}</td><td>{queue.running}</td><td>{queue.failedLastDay}</td><td>{queue.staleRunning}</td></tr>)}</tbody></table></div>
    </>}
    <details><summary>История проверок</summary>
      {history.error && <p role="alert">История недоступна: {history.error}</p>}
      {!history.loading && !history.data?.items.length && !history.error && <p>История появится после первой минутной проверки.</p>}
      <div className="table-scroll"><table className="registry-table reading-table" aria-label="История операционных проверок"><thead><tr><th>Время</th><th>Состояние</th><th>Проверки</th><th>В очереди</th></tr></thead>
        <tbody>{history.data?.items.map(item => <tr key={item.sampledAt}><td>{healthTime(item.sampledAt)}</td><td>{stateLabels[item.state]}</td><td>{item.reasonCodes.map(code => reasons[code] ?? 'Неизвестная проверка').join('; ') || 'Нет отклонений'}</td><td>{Object.values(item.jobs).reduce((total, queue) => total + queue.queued, 0)}</td></tr>)}</tbody></table></div>
      <nav className="reading-pagination" aria-label="Страницы истории мониторинга"><button className="secondary" disabled={history.loading || history.page === 1} onClick={history.previous}>Новее</button><span>Страница {history.page}</span><button className="secondary" disabled={history.loading || !history.data?.nextCursor} onClick={history.next}>Ранее</button></nav>
    </details>
    <details><summary>Доставка эксплуатационных сигналов</summary>
      {delivery.error && <p role="alert">Доставка неизвестна: {delivery.error}</p>}
      {delivery.data && <><p>{deliveryLabels[delivery.data.destination]} В ожидании: {delivery.data.pendingCount}.</p>
        <ul>{delivery.data.items.map(alert => <li key={alert.id}>{reasons[alert.code] ?? 'Неизвестная проверка'} · {alert.transition === 'OPENED' ? 'Отклонение обнаружено' : 'Работа восстановлена'} · {healthTime(alert.createdAt)} · {alert.deliveredAt ? 'Принято получателем' : alert.supersededAt ? 'Замещено новым состоянием' : alert.lastError ? 'Повтор после ошибки доставки' : 'Ожидает доставки'} · Попыток: {alert.attemptCount}</li>)}</ul></>}
    </details>
  </section>
}

function useOperationalRead<T>(path: string) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ revision: number; data?: T; error?: string } | null>(null)
  useEffect(() => {
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    let active = true
    api<T>(path, { signal: controller.signal }).then(data => {
      if (active && !controller.signal.aborted) setResult({ revision, data })
    }).catch(() => { if (active) setResult({ revision, error: 'Не удалось получить показатели. Повторите запрос.' }) })
      .finally(() => clearTimeout(timeout))
    return () => { active = false; controller.abort(); clearTimeout(timeout) }
  }, [path, revision])
  const retry = useCallback(() => setRevision(value => value + 1), [])
  const current = result?.revision === revision ? result : null
  return { data: current?.data ?? null, error: current?.error, loading: !current, retry }
}

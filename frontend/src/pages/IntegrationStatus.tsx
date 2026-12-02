import { lazy, Suspense } from 'react'
import { PilotPanel } from './PilotPanel'
import { healthTime, healthTone, statusLabel, type HealthView } from './integrationHealthModel'

const VerificationCommandReviews = lazy(() => import('./VerificationCommandReviews'))
const ReassignmentCommandReviews = lazy(() => import('./ReassignmentCommandReviews'))

const originLabels = { EMPTY: 'Снимок отсутствует', SYNTHETIC: 'Учебные данные', SNAPSHOT: 'Сохранённый снимок', MIXED: 'Снимок содержит учебные данные' }
const freshnessLabels = { EMPTY: 'Нет данных', FRESH: 'Наблюдения не старше 10 минут', STALE: 'Есть наблюдения старше 10 минут', UNKNOWN: 'Свежесть неизвестна' }
const stateLabels = { HEALTHY: 'Работает', PILOT: 'Ручной снимок', DEGRADED: 'Требует внимания', UNKNOWN: 'Неизвестно', STALE: 'Данные устарели', DISABLED: 'Отключено', UNAVAILABLE: 'Недоступно' }
const modeLabels = { AUTOMATIC: 'Автоматическое обновление', MANUAL: 'Ручное обновление', DISABLED: 'Обновление отключено' }
const connectorLabels = { VZLJOT_READ: 'Vzljot / MSSQL · чтение', VZLJOT_WRITE: 'Vzljot / MSSQL · запись', GOOGLE_SHEETS: 'Google Sheet · синхронизация' }
const reasonLabels = {
  DISABLED_BY_CONFIGURATION: 'Отключено в конфигурации.',
  LIVE_ADAPTER_NOT_IMPLEMENTED: 'Подключение запрошено в конфигурации, но рабочий адаптер ещё не реализован.',
  PILOT_NOT_REFRESHED: 'Пилот настроен; первый снимок ещё не получен.',
  PILOT_REFRESH_FAILED: 'Обновление пилота не удалось. Последний успешный снимок сохранён.',
  PILOT_SNAPSHOT_ONLY: 'Сохранены показания выбранных приборов. Автоматическое обновление отключено.',
  PILOT_AUTOMATIC_CURRENT: 'Автоматическое получение пилотных показаний завершалось успешно; данные свежие.',
  PILOT_CLOCK_INVALID: 'Время получения пилотных показаний некорректно. Свежесть неизвестна.',
  PILOT_REFRESH_STALE: 'Пилотные показания не обновлялись пять минут или дольше.',
  SOURCE_READ_DISABLED: 'Чтение источника отключено. Сохранённые данные доступны.',
  FULL_OWNER_CONFLICT: 'Обновление полного реестра заблокировано: источники реестра не согласованы.',
  FULL_ACTIVATION_CONFLICT: 'Не подтверждено разрешение на обновление полного реестра.',
  FULL_SNAPSHOT_INVALID: 'Не удалось подтвердить целостность последнего обновления полного реестра.',
  FULL_REFRESH_FAILED: 'Обновление полного реестра не удалось. Предыдущий снимок сохранён.',
  FULL_CLOCK_INVALID: 'Время публикации или попытки обновления полного реестра некорректно.',
  FULL_PAUSED: 'Обновление полного реестра приостановлено. Сохранённый снимок доступен.',
  FULL_AUTOMATIC_DISABLED: 'Автоматическое обновление полного реестра отключено.',
  FULL_REFRESH_STALE: 'Полный реестр не обновлялся три минуты или дольше.',
  FULL_LEASE_EXPIRED: 'Попытка обновления полного реестра превысила допустимое время.',
  FULL_RUNTIME_MISSING: 'Не подтверждено выполнение обновлений полного реестра.',
  FULL_RUNTIME_EPOCH_MISMATCH: 'Попытка относится к предыдущим настройкам обновления реестра.',
  FULL_EPOCH_MISMATCH: 'Реестр ещё не обновлён после изменения настроек обновления.',
  FULL_NOT_REFRESHED: 'Нет подтверждённой успешной публикации полного реестра.',
  FULL_STATE_UNKNOWN: 'Недостаточно сведений о состоянии полного реестра.',
  FULL_SNAPSHOT_CURRENT: 'Полный реестр успешно опубликован; автоматическое обновление включено, данные свежие.',
  WRITE_GATE_LOCKED: 'Запись заблокирована до реализации и проверки защитного шлюза.',
}

export function IntegrationBanner({ view, onOpen }: { view: HealthView; onOpen: () => void }) {
  const { health, failed } = view
  return <div className={`banner ${!failed && health?.state === 'HEALTHY' ? 'healthy-banner' : 'warning-banner'}`} role="status">
    <span className="banner-icon" aria-hidden="true">{!failed && health?.state === 'HEALTHY' ? '✓' : '!'}</span>
    <div><strong>{statusLabel(view)}</strong><p>{failed ? 'Не удалось обновить состояние. Последние сведения могут быть устаревшими.'
      : health ? `${originLabels[health.snapshot.origin]}. ${freshnessLabels[health.snapshot.freshness]}.` : 'Получаем состояние источников и сохранённого снимка.'}</p></div>
    <button className="text-button" onClick={onOpen}>Состояние интеграций →</button>
  </div>
}

export function IntegrationStatusPage({ view, canManage = false }: { view: HealthView; canManage?: boolean }) {
  const { health, failed, refresh } = view
  return <>
    <div className="page-heading"><div><p className="breadcrumbs">Главная / Интеграции</p><h1>Состояние интеграций</h1><p>Доступность источников и возраст сохранённых наблюдений.</p></div>
      <button className="secondary" onClick={refresh}>Обновить состояние</button></div>
    {canManage && <PilotPanel onRefresh={refresh} />}
    {failed && <div className="alert error" role="alert">Состояние неизвестно: не удалось обновить сведения. {health && 'Ниже показан последний полученный ответ.'}</div>}
    {!health ? <p className="muted">{failed ? 'Проверьте соединение и повторите запрос.' : 'Загружаем состояние…'}</p> : <>
      <p className="muted">{statusLabel(view)} · Сведения получены: {healthTime(health.checkedAt)} · Обновление каждые 30 секунд</p>
      <section className="panel health-panel" aria-label="Внешние источники"><h2>Внешние источники</h2>
        <IntegrationConnectors view={view} />
        <p className="muted">Сведения основаны на сохранённых результатах обновлений. Открытие этой страницы не обращается к Vzljot. Свежий снимок не гарантирует доступность источника в следующую минуту.</p>
      </section>
      {health.refreshes.length > 0 && <section className="panel health-panel" aria-label="Обновление данных"><h2>Обновление данных</h2>
        {health.refreshes.map(item => <article className="refresh-evidence" key={item.code} aria-label={item.code === 'FULL_INVENTORY' ? 'Полный реестр Vzljot' : 'Пилотные показания СПТ940'}>
          <div className="health-connector"><span className={`status-dot ${healthTone(item.state, failed)}`} aria-hidden="true" />
            <div><h3>{item.code === 'FULL_INVENTORY' ? 'Полный реестр Vzljot' : 'Пилотные показания СПТ940'}</h3><p>{modeLabels[item.mode]}</p></div>
            <span className="state-pill">{stateLabels[item.state]}</span></div>
          <p>{reasonLabels[item.reasonCode]}</p>
          <dl className="health-facts">
            <div><dt>Последнее успешное обновление</dt><dd>{item.sourceAgeSeconds === null ? 'Нет подтверждённых данных' : `${Math.floor(item.sourceAgeSeconds)} с назад на момент проверки`}</dd></div>
            <div><dt>Порог устаревания</dt><dd>{item.staleAfterSeconds / 60} мин</dd></div>
            {item.code === 'FULL_INVENTORY' && <div><dt>Источников под наблюдением</dt><dd>{item.monitoredInstallations}</dd></div>}
          </dl>
          {item.code === 'PILOT_READINGS' && <p className="muted">Показания выбранных приборов обновляются отдельно от полного реестра. Свежесть получения не означает, что сам архив относится к сегодняшнему дню.</p>}
        </article>)}
      </section>}
      <section className="panel health-panel" aria-label="Сохранённый снимок"><h2>{originLabels[health.snapshot.origin]}</h2>
        <p>{freshnessLabels[health.snapshot.freshness]}</p>
        {health.snapshot.syntheticRecordCount > 0 && <div className="safety-note">Учебные записи не подтверждают подключение к Vzljot или актуальность реальных данных.</div>}
        <dl className="health-facts">
          <div><dt>Записей в справочниках</dt><dd>{health.snapshot.recordCount}</dd></div>
          <div><dt>Из них учебных</dt><dd>{health.snapshot.syntheticRecordCount}</dd></div>
          <div><dt>Самое старое наблюдение</dt><dd>{healthTime(health.snapshot.oldestObservedAt)}</dd></div>
          <div><dt>Самое новое наблюдение</dt><dd>{healthTime(health.snapshot.newestObservedAt)}</dd></div>
        </dl>
        <p className="muted">Учтены активные адреса, узлы, схемы, приборы и связи. Возраст определяется по самому старому наблюдению, а не по дате изменения записи в источнике. Это не подтверждение полного обновления реестра.</p>
      </section>
    </>}
    {canManage && <Suspense fallback={<p role="status">Загружаем список команд для проверки…</p>}>
      <VerificationCommandReviews />
      <ReassignmentCommandReviews />
    </Suspense>}
  </>
}

export function IntegrationConnectors({ view }: { view: HealthView }) {
  const { health, failed } = view
  if (!health) return <p className="muted">{failed ? 'Состояние обновления неизвестно.' : 'Получаем состояние обновлений…'}</p>
  return <>{health.connectors.map(connector => <div className="health-connector" key={connector.code}>
    <span className={`status-dot ${healthTone(connector.state, failed)}`} aria-hidden="true" />
    <div><strong>{connectorLabels[connector.code]}</strong><p>{reasonLabels[connector.reasonCode]}</p></div>
    <span className="state-pill">{stateLabels[connector.state]}</span>
  </div>)}</>
}

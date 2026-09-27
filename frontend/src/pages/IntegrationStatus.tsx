import { PilotPanel } from './PilotPanel'
import { healthTime, statusLabel, type HealthView } from './integrationHealthModel'

const originLabels = { EMPTY: 'Снимок отсутствует', SYNTHETIC: 'Учебные данные', SNAPSHOT: 'Сохранённый снимок', MIXED: 'Снимок содержит учебные данные' }
const freshnessLabels = { EMPTY: 'Нет данных', FRESH: 'Наблюдения не старше 10 минут', STALE: 'Есть наблюдения старше 10 минут', UNKNOWN: 'Свежесть неизвестна' }
const connectorLabels = { VZLJOT_READ: 'Vzljot / MSSQL · чтение', VZLJOT_WRITE: 'Vzljot / MSSQL · запись', GOOGLE_SHEETS: 'Google Sheet · синхронизация' }
const reasonLabels = {
  DISABLED_BY_CONFIGURATION: 'Отключено в конфигурации.',
  LIVE_ADAPTER_NOT_IMPLEMENTED: 'Подключение запрошено в конфигурации, но рабочий адаптер ещё не реализован.',
  PILOT_NOT_REFRESHED: 'Пилот настроен; первый снимок ещё не получен.',
  PILOT_REFRESH_FAILED: 'Обновление пилота не удалось. Последний успешный снимок сохранён.',
  PILOT_SNAPSHOT_ONLY: 'Пилотный снимок получен. Обновление вручную; текущее соединение не проверяется.',
  WRITE_GATE_LOCKED: 'Запись заблокирована до реализации и проверки защитного шлюза.',
}

export function IntegrationBanner({ view, onOpen }: { view: HealthView; onOpen: () => void }) {
  const { health, failed } = view
  return <div className="banner warning-banner" role="status">
    <span className="banner-icon" aria-hidden="true">!</span>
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
        {health.connectors.map(connector => <div className="health-connector" key={connector.code}>
          <span className={`status-dot ${connector.state === 'UNAVAILABLE' ? 'error' : 'warning'}`} aria-hidden="true" />
          <div><strong>{connectorLabels[connector.code]}</strong><p>{reasonLabels[connector.reasonCode]}</p></div>
          <span className="state-pill">{connector.state === 'PILOT' ? 'Пилотный снимок' : connector.state === 'DISABLED' ? 'Отключено' : 'Недоступно'}</span>
        </div>)}
        <p className="muted">Состояние отражает конфигурацию и результат ручного обновления пилота. Фоновый опрос внешних подключений не выполняется.</p>
      </section>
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
  </>
}

import type { ReactNode } from 'react'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'

type Conflict = components['schemas']['SheetShadowConflict']

const issueLabels: Record<Conflict['stateAtIntake'], string> = {
  STALE_BASE: 'Устаревшая исходная версия',
  BASE_AHEAD: 'Версия таблицы опережает приложение',
  TARGET_MISSING: 'Запись не найдена',
  TARGET_NOT_EDITABLE: 'Запись закрыта для изменений',
  UNBOUND: 'Ячейка без привязки',
  FORMULA: 'Формула в ячейке',
}

const valueSourceLabels: Record<Conflict['incomingValueSource'], string> = {
  EDIT_EVENT: 'Из события правки',
  CELL_DISPLAY: 'Из отображаемого значения ячейки',
  CELL_FORMULA: 'Текст формулы',
}

const resolutionLabels: Record<components['schemas']['SheetShadowResolutionChoice'], string> = {
  KEEP_APPLICATION: 'Сохранено значение приложения',
  USE_SHEET: 'Принято значение таблицы',
  USE_CORRECTED: 'Принято уточнённое значение',
}

export function SheetConflictEvidence({ conflict, currentUnavailable, children }: {
  conflict: Conflict; currentUnavailable?: boolean; children?: ReactNode
}) {
  const app = conflict.currentApplication
  const resolution = conflict.resolution
  return <details className="sheet-conflict-evidence">
    <summary>
      Строка журнала {conflict.logRow} · {conflict.targetKind === 'UUTE' ? 'УУТЭ' : 'Неисправность'} · {conflict.fieldCode} · {issueLabels[conflict.stateAtIntake]}
    </summary>
    <dl className="health-facts">
      <div><dt>Запись</dt><dd>{conflict.recordId ?? 'Нет привязки'}</dd></div>
      <div><dt>ID события</dt><dd>{conflict.eventId}</dd></div>
      <div><dt>Ячейка</dt><dd>Лист {conflict.sourceTabId}, строка {conflict.sourceRow}, столбец {conflict.sourceColumn}</dd></div>
      <div><dt>Правка зафиксирована в таблице</dt><dd>{healthTime(conflict.observedAt)}</dd></div>
      <div><dt>Событие получено приложением</dt><dd>{healthTime(conflict.ingestedAt)}</dd></div>
      {conflict.sheetActorEmail && <div><dt>Автор правки в таблице</dt><dd>{conflict.sheetActorEmail}</dd></div>}
    </dl>
    <div className="sheet-conflict-values">
      <div>
        <h3>До изменения в таблице</h3>
        <p>Исходная версия <strong>{conflict.baseVersion ?? 'Нет данных'}</strong></p>
        {conflict.oldValueKnown && conflict.oldRawValue !== null
          ? <ExactValue value={conflict.oldRawValue} />
          : <p>Не зафиксировано</p>}
      </div>
      <div>
        <h3>Изменение в таблице</h3>
        <p>{valueSourceLabels[conflict.incomingValueSource]}</p>
        <ExactValue value={conflict.incomingRawValue} />
      </div>
      <div>
        <h3>{currentUnavailable ? 'Последние сведения из приложения' : 'В приложении сейчас'}</h3>
        <p>Версия при получении события <strong>{conflict.versionAtIntake ?? 'Нет данных'}</strong></p>
        {app ? <>
          <p>Текущая версия <strong>{app.version}</strong> · {app.editable ? 'Запись доступна для изменений' : 'Запись закрыта для изменений'}</p>
          {app.value == null ? <p>Значение не задано</p>
            : <ExactValue value={typeof app.value === 'string' ? app.value : JSON.stringify(app.value)} />}
          {app.updatedAt && <p>Запись обновлена {healthTime(app.updatedAt)}</p>}
          {app.updatedBy && <p>ID автора последнего изменения записи <code>{app.updatedBy}</code></p>}
        </> : <p>{currentUnavailable ? 'Сведения требуют обновления' : 'Запись недоступна'}</p>}
      </div>
    </div>
    {resolution && <dl className="health-facts">
      <div><dt>Решение</dt><dd>{resolutionLabels[resolution.choice]}</dd></div>
      <div><dt>Версии до и после решения</dt><dd>{resolution.versionBefore} → {resolution.versionAfter}</dd></div>
      <div><dt>Решение принято</dt><dd>{healthTime(resolution.resolvedAt)}</dd></div>
      <div><dt>ID администратора</dt><dd>{resolution.resolvedBy}</dd></div>
      <div><dt>ID записи в истории</dt><dd>{resolution.historyEventId}</dd></div>
    </dl>}
    {children}
  </details>
}

export function ExactValue({ value }: { value: string }) {
  return value === '' ? <p>Пустая строка</p> : <pre className="sheet-conflict-value">{value}</pre>
}

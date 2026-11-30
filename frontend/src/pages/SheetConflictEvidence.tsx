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

export function SheetConflictEvidence({ conflict }: { conflict: Conflict }) {
  const app = conflict.currentApplication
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
        <h3>В приложении сейчас</h3>
        <p>Версия при получении события <strong>{conflict.versionAtIntake ?? 'Нет данных'}</strong></p>
        {app ? <>
          <p>Текущая версия <strong>{app.version}</strong> · {app.editable ? 'Запись доступна для изменений' : 'Запись закрыта для изменений'}</p>
          {app.value == null ? <p>Значение не задано</p>
            : <ExactValue value={typeof app.value === 'string' ? app.value : JSON.stringify(app.value)} />}
          {app.updatedAt && <p>Запись обновлена {healthTime(app.updatedAt)}</p>}
          {app.updatedBy && <p>ID автора последнего изменения записи <code>{app.updatedBy}</code></p>}
        </> : <p>Запись недоступна</p>}
      </div>
    </div>
  </details>
}

function ExactValue({ value }: { value: string }) {
  return value === '' ? <p>Пустая строка</p> : <pre className="sheet-conflict-value">{value}</pre>
}

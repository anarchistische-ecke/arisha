import { defaultInventoryLayout, orderedColumns, visibleColumns, type InventoryLayout, type InventoryResource, frozenUuteColumns, uuteGroups, defaultUuteCollapsed } from './inventoryLayoutModel'

export function InventoryLayoutControls({ resource, value, onChange }: {
  resource: InventoryResource; value: InventoryLayout; onChange: (value: InventoryLayout) => void
}) {
  const columns = orderedColumns(resource, value)
  function move(index: number, direction: number) {
    if (resource === 'UUTES' && columns[index][3] !== columns[index + direction][3]) return
    const order = columns.map(([id]) => id)
    ;[order[index], order[index + direction]] = [order[index + direction], order[index]]
    onChange({ ...value, columnOrder: order })
  }
  return <details className="inventory-layout"><summary>Вид таблицы</summary>
    <div className="inventory-layout-options">
      <label>Плотность строк<select value={value.density} onChange={event => onChange({ ...value, density: event.target.value as InventoryLayout['density'] })}>
        <option value="COMPACT">Компактная</option><option value="COMFORTABLE">Комфортная</option>
      </select></label>
      {resource === 'UUTES' && <p>Всегда видимы: №, ЖЭС, РСО, адрес и УУТЭ. Их порядок и ширина защищены.</p>}
      <fieldset><legend>Столбцы: видимость, порядок и ширина</legend>{columns.map(([id, label, width], index) => <div className="layout-column" key={id}>
        <label><input aria-label={`Показать столбец: ${label}`} type="checkbox" checked={!value.hiddenColumns.includes(id)} onChange={event => onChange({ ...value, hiddenColumns: event.target.checked ? value.hiddenColumns.filter(column => column !== id) : [...value.hiddenColumns, id] })} />{label}</label>
        <button className="secondary" disabled={index === 0 || (resource === 'UUTES' && columns[index - 1]?.[3] !== columns[index][3])} aria-label={`Сдвинуть влево: ${label}`} onClick={() => move(index, -1)}>←</button>
        <button className="secondary" disabled={index === columns.length - 1 || (resource === 'UUTES' && columns[index + 1]?.[3] !== columns[index][3])} aria-label={`Сдвинуть вправо: ${label}`} onClick={() => move(index, 1)}>→</button>
        <label>Ширина <input aria-label={`Ширина столбца: ${label}`} type="range" min={80} max={600} step={1} value={value.columnWidths[id] ?? width} onChange={event => onChange({ ...value, columnWidths: { ...value.columnWidths, [id]: Number(event.target.value) } })} /><output>{value.columnWidths[id] ?? width} px</output></label>
      </div>)}</fieldset>
      <p>Столбцы идентичности и выбора всегда видимы. Порядок групп фиксирован; столбцы можно переставлять внутри группы. Сохраните представление, чтобы использовать этот вид снова.</p>
      <button className="secondary" onClick={() => onChange(defaultInventoryLayout)}>Сбросить вид таблицы</button>
    </div>
  </details>
}

export function InventoryColumnWidths({ resource, layout }: { resource: InventoryResource; layout: InventoryLayout }) {
  return <colgroup><col style={{ width: 44 }} />{resource === 'UUTES' ? frozenUuteColumns.map(([id, , width]) => <col key={id} style={{ width }} />) : <col style={{ width: 300 }} />}

    {visibleColumns(resource, layout).map(([id, , width]) => <col key={id} style={{ width: layout.columnWidths[id] ?? width }} />)}
  </colgroup>
}

export function UuteColumnGroups({ value, onChange }: { value: InventoryLayout; onChange: (value: InventoryLayout) => void }) {
  const collapsed = value.collapsedGroups ?? defaultUuteCollapsed
  return <div className="registry-column-groups" aria-label="Группы столбцов УУТЭ">
    <strong>Как в Google Таблице</strong>
    {uuteGroups.map(([id, label]) => {
      const hidden = collapsed.some(group => group === id)
      return <button key={id} type="button" className="secondary" aria-expanded={!hidden}
        aria-label={`${hidden ? 'Развернуть' : 'Свернуть'} «${label}»`}
        onClick={() => onChange({ ...value, collapsedGroups: hidden ? collapsed.filter(group => group !== id) : [...collapsed, id] })}>
        {hidden ? '+' : '−'} {label}
      </button>
    })}
    <button type="button" className="secondary" onClick={() => onChange(defaultInventoryLayout)}>Вернуть вид «Как в Google Таблице»</button>
  </div>
}

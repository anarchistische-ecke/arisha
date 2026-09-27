import { defaultInventoryLayout, orderedColumns, visibleColumns, type InventoryLayout, type InventoryResource } from './inventoryLayoutModel'

export function InventoryLayoutControls({ resource, value, onChange }: {
  resource: InventoryResource; value: InventoryLayout; onChange: (value: InventoryLayout) => void
}) {
  const columns = orderedColumns(resource, value)
  function move(index: number, direction: number) {
    const order = columns.map(([id]) => id)
    ;[order[index], order[index + direction]] = [order[index + direction], order[index]]
    onChange({ ...value, columnOrder: order })
  }
  return <details className="inventory-layout"><summary>Вид таблицы</summary>
    <div className="inventory-layout-options">
      <label>Плотность строк<select value={value.density} onChange={event => onChange({ ...value, density: event.target.value as InventoryLayout['density'] })}>
        <option value="COMPACT">Компактная</option><option value="COMFORTABLE">Комфортная</option>
      </select></label>
      <fieldset><legend>Столбцы: видимость, порядок и ширина</legend>{columns.map(([id, label, width], index) => <div className="layout-column" key={id}>
        <label><input aria-label={`Показать столбец: ${label}`} type="checkbox" checked={!value.hiddenColumns.includes(id)} onChange={event => onChange({ ...value, hiddenColumns: event.target.checked ? value.hiddenColumns.filter(column => column !== id) : [...value.hiddenColumns, id] })} />{label}</label>
        <button className="secondary" disabled={index === 0} aria-label={`Сдвинуть влево: ${label}`} onClick={() => move(index, -1)}>←</button>
        <button className="secondary" disabled={index === columns.length - 1} aria-label={`Сдвинуть вправо: ${label}`} onClick={() => move(index, 1)}>→</button>
        <label>Ширина <input aria-label={`Ширина столбца: ${label}`} type="range" min={80} max={600} step={1} value={value.columnWidths[id] ?? width} onChange={event => onChange({ ...value, columnWidths: { ...value.columnWidths, [id]: Number(event.target.value) } })} /><output>{value.columnWidths[id] ?? width} px</output></label>
      </div>)}</fieldset>
      <p>Столбцы идентичности и выбора всегда видимы и стоят перед настраиваемыми столбцами. Сохраните представление, чтобы использовать этот вид снова.</p>
      <button className="secondary" onClick={() => onChange(defaultInventoryLayout)}>Сбросить вид таблицы</button>
    </div>
  </details>
}

export function InventoryColumnWidths({ resource, layout }: { resource: InventoryResource; layout: InventoryLayout }) {
  return <colgroup><col style={{ width: 44 }} /><col style={{ width: 300 }} />
    {resource === 'UUTES' && <><col style={{ width: 180 }} /><col style={{ width: 180 }} /></>}
    {visibleColumns(resource, layout).map(([id, , width]) => <col key={id} style={{ width: layout.columnWidths[id] ?? width }} />)}
  </colgroup>
}

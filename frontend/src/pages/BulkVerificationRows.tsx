import type { components } from '../api/generated'

type Row = components['schemas']['BulkVerificationPreview']['rows'][number]

const reasons: Record<Row['reason'], string> = {
  READY: 'Готово к изменению',
  UNCHANGED: 'Без изменений',
  DUPLICATE_DEVICE_IN_UPLOAD: 'Прибор повторяется в файле',
  MISSING_NAME_OR_SERIAL: 'Нет названия или серийного номера',
  INVALID_DATE: 'Некорректная дата',
  INVALID_CELLS: 'Некорректные ячейки',
  SERIAL_NOT_FOUND: 'Прибор не найден',
  SERIAL_NOT_UNIQUE: 'Неоднозначное совпадение',
}

function formatDate(value: string | null | undefined) {
  return value ? value.split('-').reverse().join('.') : '—'
}

export function BulkVerificationRows({ rows }: { rows: readonly Row[] }) {
  return <div className="table-scroll bulk-preview-table" role="region" tabIndex={0}
    aria-label="Строки предварительной проверки">
    <table className="registry-table">
      <thead><tr>
        <th scope="col">Строка</th>
        <th scope="col">Серийный номер</th>
        <th scope="col">Прибор</th>
        <th scope="col">Текущая дата</th>
        <th scope="col">Новая дата</th>
        <th scope="col">Результат</th>
      </tr></thead>
      <tbody>{rows.map(row => <tr key={row.row}>
        <th scope="row">{row.row}</th>
        <td>{row.serial || '—'}</td>
        <td>{(row.device?.name ?? row.name) || '—'}</td>
        <td>{formatDate(row.device?.currentDate)}</td>
        <td>{formatDate(row.proposedDate)}</td>
        <td>{reasons[row.reason]}</td>
      </tr>)}</tbody>
    </table>
  </div>
}

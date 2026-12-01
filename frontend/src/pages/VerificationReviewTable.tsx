import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'

export type PendingVerificationReview = components['schemas']['PendingVerificationCommandReview']

const outcomes: Record<PendingVerificationReview['outcome'], string> = {
  SOURCE_UNCERTAIN: 'Результат во Взлёт неизвестен',
  LEASE_EXPIRED: 'Истёк срок выполнения',
}

type Props = {
  rows: PendingVerificationReview[]
  selectedId?: string
  disabled: boolean
  onSelect: (row: PendingVerificationReview) => void
}

export function VerificationReviewTable({ rows, selectedId, disabled, onSelect }: Props) {
  return <div className="table-scroll">
    <table className="registry-table" aria-label="Команды поверки на проверке">
      <thead><tr>
        <th scope="col">Прибор</th>
        <th scope="col">Строка файла</th>
        <th scope="col">Причина проверки</th>
        <th scope="col">Ожидает с</th>
        <th scope="col">Действие</th>
      </tr></thead>
      <tbody>{rows.map(row => <tr key={row.id}>
        <td><code>{row.deviceId}</code></td>
        <td>{row.row}</td>
        <td>{outcomes[row.outcome]}</td>
        <td>{healthTime(row.reviewRequiredAt)}</td>
        <td><button type="button" className="secondary" disabled={disabled} aria-pressed={selectedId === row.id}
          aria-label={`Проверить команду поверки, строка ${row.row}, ${row.id}`} onClick={() => onSelect(row)}>
          Проверить
        </button></td>
      </tr>)}</tbody>
    </table>
  </div>
}

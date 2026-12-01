import type { components } from '../api/generated'

export type VerificationCommand = components['schemas']['BulkVerificationCommand']

type VerificationCommandState = VerificationCommand['state']
type VerificationCommandOutcome = VerificationCommand['outcome']

type Props = {
  commands: VerificationCommand[]
  names: ReadonlyMap<number, string | undefined>
}

const STATE_LABELS: Record<VerificationCommandState, string> = {
  PENDING: 'В ожидании',
  EXECUTING: 'Выполняется',
  SUCCEEDED: 'Успешно',
  FAILED: 'Ошибка',
  NEEDS_REVIEW: 'Требует проверки'
}

const OUTCOME_LABELS: Record<NonNullable<VerificationCommandOutcome>, string> = {
  APPLIED: 'Применено',
  SOURCE_STALE: 'Данные прибора изменились',
  WRITE_CONTRACT_CHANGED: 'Контракт записи изменён',
  AUTHORIZATION_REVOKED: 'Доступ отозван',
  SOURCE_UNCERTAIN: 'Результат во Взлёт неизвестен',
  LEASE_EXPIRED: 'Истёк срок выполнения',
  REVIEW_APPLIED: 'Применение подтверждено',
  REVIEW_NOT_APPLIED: 'Проверка подтвердила отсутствие изменения'
}

export function VerificationCommandTable({ commands, names }: Props) {
  return (
    <div className="report-runs-scroll">
      <table className="report-run-table" aria-label="Результаты изменений дат поверки">
        <thead>
          <tr>
            <th scope="col">Строка</th>
            <th scope="col">Прибор</th>
            <th scope="col">Состояние</th>
            <th scope="col">Результат</th>
            <th scope="col">Событие истории</th>
          </tr>
        </thead>
        <tbody>
          {commands.map((command) => {
            const name = names.get(command.row) ?? command.deviceId
            const outcome = command.outcome
              ? OUTCOME_LABELS[command.outcome]
              : '—'
            const eventId = command.changeEventId ?? '—'

            return (
              <tr key={command.id}>
                <th scope="row">{command.row}</th>
                <td>{name}</td>
                <td>{STATE_LABELS[command.state]}</td>
                <td>{outcome}</td>
                <td><code>{eventId}</code></td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}

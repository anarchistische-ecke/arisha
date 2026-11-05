import type { IssueRollup as Rollup } from '../api/client'
import { issuePriorityLabels, issueTime } from './issueModel'
import './issues.css'
import { useIssueRollups } from './useIssueRollups'

type View = ReturnType<typeof useIssueRollups>
export function IssueRollupStatus({ view }: { view: View }) {
  return <div className="issue-rollup-status">
    {view.loading && <span role="status">Загрузка сводки неисправностей…</span>}
    {view.error && <span role="alert">{view.error}</span>}
    <button className="secondary" type="button" disabled={view.loading} onClick={view.retry}>Обновить сводку неисправностей</button>
  </div>
}
export function IssueRollupBadge({ rollup, loading, onOpen }: { rollup?: Rollup; loading: boolean; onOpen?: () => void }) {
  const label = rollup ? `Открыто: ${rollup.openCount} · всего: ${rollup.totalCount}` : loading ? 'Сводка загружается…' : 'Сводка недоступна'
  return <div className="issue-rollup-badge">
    {onOpen ? <button className="text-button" type="button" aria-label={`Открыть неисправности: ${label}`} onClick={event => { event.stopPropagation(); onOpen() }}>{label}</button> : <small>{label}</small>}
    {rollup?.highestOpenPriority && <small>Приоритет: {issuePriorityLabels[rollup.highestOpenPriority]}</small>}
    {!!rollup?.overdueCount && <small className="issue-overdue">Просрочено: {rollup.overdueCount}</small>}
  </div>
}
export function RelatedIssues({ entityType, id, onOpen }: { entityType: 'UUTE' | 'DEVICE'; id: string; onOpen?: () => void }) {
  const view = useIssueRollups(entityType, [id])
  const item = view.items?.get(id)
  return <section className="related-issues" aria-label="Связанные неисправности"><h3>Неисправности</h3>
    <IssueRollupStatus view={view} />
    <p className="muted">{entityType === 'DEVICE' ? 'Только неисправности, явно связанные с этим прибором. Общие неисправности УУТЭ не назначаются каждому прибору.' : 'Структурированные неисправности этого УУТЭ. Исторические ячейки исходной таблицы не считаются текущими неисправностями.'}</p>
    {onOpen && <button className="secondary" type="button" onClick={onOpen}>Все связанные неисправности →</button>}
    {item && <>
      <IssueRollupBadge rollup={item} loading={false} onOpen={onOpen} />
      <p>Устранено: {item.resolvedCount} · отменено: {item.cancelledCount}</p>
      {item.earliestDueDate && <p>Ближайший срок открытых работ: {item.earliestDueDate}</p>}
      {item.activeHasMore && <p className="muted">Предпросмотр: {item.previewedActiveCount} из {item.openCount} открытых. Все записи доступны в списке неисправностей.</p>}
      <p className="muted">Активные работы показаны по приоритету и сроку, до пяти записей; длинный текст сокращён.</p>
      <dl>{([
        ['Общие неисправности', item.faultSummary], ['Требуемые работы', item.requiredAction], ['Результаты работы и последней проверки', item.verificationResult],
        ['Материалы', item.materialNeed], ['Оборудование и количество', item.requiredEquipment], ['Закупка', item.procurementStatus], ['Даты работ', item.workDateSummary],
      ] as const).map(([label, value]) => <div key={label}><dt>{label}</dt><dd className="issue-rollup-text">{value ?? '—'}</dd></div>)}</dl>
      {item.lastResolved && <div className="issue-last-resolved"><h4>Последняя устранённая неисправность · INC-{item.lastResolved.number}</h4><p>{issueTime(item.lastResolved.resolvedAt)} МСК</p><p className="issue-rollup-text">{item.lastResolved.resolutionSummary}</p><p className="issue-rollup-text">{item.lastResolved.verificationResult}</p></div>}
      {item.lastUpdatedAt && <small>Последнее изменение в приложении: {issueTime(item.lastUpdatedAt)} МСК</small>}
    </>}
  </section>
}

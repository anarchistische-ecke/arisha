import { type Address, type NodePage } from '../api/client'
import { healthTime } from './integrationHealthModel'
import { InventoryDetailStatus, InventoryNavigation } from './InventoryNavigation'
import { useInventoryDetail, useInventoryPage } from './useInventoryPage'

export function AddressPage({ id, onBack }: { id: string; onBack: () => void }) {
  const detail = useInventoryDetail<Address>('/addresses', id)
  const page = useInventoryPage<NodePage>(`/addresses/${encodeURIComponent(id)}/nodes?limit=50`)
  const address = detail.data
  return <>
    <div className="page-heading"><div><p className="breadcrumbs">Главная / Адреса / Карточка</p><h1>Карточка адреса</h1></div>
      <button className="secondary" onClick={onBack}>К реестру УУТЭ</button></div>
    <InventoryDetailStatus {...detail} close={onBack} />
    {address && <section className="panel health-panel"><h2>{address.fullPath}</h2>
      <dl className="health-facts"><div><dt>Идентификатор Vzljot</dt><dd>Address {address.vzljotAddressId}</dd></div>
        <div><dt>Состояние</dt><dd>{address.active ? 'Активен' : 'Неактивен'}</dd></div>
        <div><dt>Дочерних адресов</dt><dd>{address.childCount}</dd></div>
        <div><dt>Активных узлов</dt><dd>{address.nodeCount}</dd></div>
        <div><dt>Наблюдение</dt><dd>{healthTime(address.observedAt)}</dd></div></dl>
      <h3>Узлы Vzljot по адресу</h3><p className="muted">Узел не означает проверенную бизнес-привязку УУТЭ.</p>
      {page.loading ? <p role="status">Загружаем узлы…</p> : page.data && <ul>{page.data.items.map(node =>
        <li key={node.id}>{node.name} · Node {node.vzljotNodeId} · Схем: {node.meteringSchemeCount} · Приборов: {node.attachedDeviceCount}</li>)}</ul>}
      {page.data?.items.length === 0 && <p>Активных узлов нет.</p>}
      <InventoryNavigation {...page} hasNext={!!page.data?.nextCursor} />
    </section>}
  </>
}

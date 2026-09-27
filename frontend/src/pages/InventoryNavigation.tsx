export function InventoryNavigation({ page, loading, error, hasNext, next, previous, retry }: {
  page: number; loading: boolean; error?: string; hasNext: boolean;
  next: () => void; previous: () => void; retry: () => void;
}) {
  return <nav className="inventory-pagination" aria-label="Страницы реестра">
    <button className="secondary" disabled={page === 1 || loading} onClick={previous}>Предыдущая</button>
    <span role="status">Страница {page}{loading ? ' · Загрузка…' : ''}</span>
    <button className="secondary" disabled={!hasNext || loading} onClick={next}>Следующая</button>
    {error && <div className="alert error" role="alert">{error} <button className="secondary" onClick={retry}>Повторить</button></div>}
  </nav>
}

export function InventoryDetailStatus({ loading, error, close, retry }: {
  loading: boolean; error?: string; close: () => void; retry: () => void;
}) {
  if (!loading && !error) return null
  return <div className="inventory-detail-status">
    {loading ? <span role="status">Загружаем карточку…</span> : <span role="alert">{error}</span>}
    {error && <button className="secondary" onClick={retry}>Повторить загрузку карточки</button>}
    <button className="secondary" onClick={close}>Отменить открытие карточки</button>
  </div>
}

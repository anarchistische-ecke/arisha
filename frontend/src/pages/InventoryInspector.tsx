import { useLayoutEffect, useRef, type ReactNode } from 'react'

export function InventoryInspector({ label, onClose, children, wide = false }: { wide?: boolean; label: string; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null)
  useLayoutEffect(() => {
    const element = dialog.current!
    element.showModal()
    element.querySelector<HTMLElement>('[data-inspector-close]')?.focus({ preventScroll: true })
    return () => element.close()
  }, [])
  return <dialog ref={dialog} className="inspector-backdrop" aria-label={label} onCancel={event => { event.preventDefault(); onClose() }}
    onClick={event => { if (event.target === event.currentTarget) onClose() }}>
    <aside className={wide ? 'inspector readings-inspector' : 'inspector'}>{children}</aside>
  </dialog>
}

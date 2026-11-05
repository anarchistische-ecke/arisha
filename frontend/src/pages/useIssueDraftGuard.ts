import { useEffect } from 'react'

export const workspaceNavigateEvent = 'vzljot:workspace-navigate'
export function confirmIssueClose(dirty: boolean) {
  return !dirty || window.confirm('Есть несохранённый черновик или неподтверждённая отправка. Закрыть его? При потере ответа сначала рекомендуется повторить отправку тем же ключом.')
}
export function useIssueDraftGuard(dirty: boolean) {
  useEffect(() => {
    if (!dirty) return
    const unload = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = '' }
    const navigate = (event: Event) => { if (!confirmIssueClose(true)) event.preventDefault() }
    window.addEventListener('beforeunload', unload)
    window.addEventListener(workspaceNavigateEvent, navigate)
    return () => { window.removeEventListener('beforeunload', unload); window.removeEventListener(workspaceNavigateEvent, navigate) }
  }, [dirty])
}

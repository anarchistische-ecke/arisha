import { useSyncExternalStore } from 'react'

const NARROW_QUERY = '(max-width: 700px)'

function subscribe(onChange: () => void): () => void {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {}
  const result = window.matchMedia(NARROW_QUERY)
  if (typeof result.addEventListener === 'function') {
    result.addEventListener('change', onChange)
    return () => result.removeEventListener('change', onChange)
  }
  if (typeof result.addListener === 'function') {
    result.addListener(onChange)
    return () => result.removeListener(onChange)
  }
  return () => {}
}

function getSnapshot(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  return window.matchMedia(NARROW_QUERY).matches
}

function getServerSnapshot(): boolean {
  return false
}

export function useNarrowRegistry(): boolean {
  return useSyncExternalStore(subscribe, getSnapshot, getServerSnapshot)
}

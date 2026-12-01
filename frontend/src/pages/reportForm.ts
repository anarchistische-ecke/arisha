export function reportDeviceIds(value: FormDataEntryValue | null): number[] | null {
  const raw = String(value ?? '').trim()
  const tokens = raw ? raw.split(/[\s,;]+/) : []
  const ids = tokens.map(Number)
  return tokens.length > 200 || tokens.some((token, index) => !/^\d+$/.test(token) || ids[index] < 1 || ids[index] > 2147483647)
    ? null : ids
}

export function reportFormatSettings(form: FormData, keys: string[]) {
  return Object.fromEntries(keys.flatMap(key => {
    const value = String(form.get(key) ?? '')
    return value ? [[key, value]] : []
  }))
}

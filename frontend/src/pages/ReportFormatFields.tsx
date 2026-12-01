export function ReportFormatFields({ keys, settings = {} }: { keys: string[]; settings?: Record<string, string> }) {
  if (!keys.length) return null
  return <details>
    <summary>Необязательные настройки формата</summary>
    <div className="report-run-inputs">
      {keys.map(key => <label key={key}>
        {key}<input name={key} type="text" maxLength={4096} spellCheck={false} defaultValue={settings[key]} />
      </label>)}
    </div>
  </details>
}

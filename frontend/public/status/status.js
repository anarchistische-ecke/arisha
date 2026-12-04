const COMPONENTS = [
  ['overall', 'Платформа УУТЭ', 'Совокупное состояние приложения и всех включённых компонентов.'],
  ['application', 'Веб-приложение и API', 'Приложение отвечает через входной HTTPS-шлюз.'],
  ['database', 'База данных', 'Доступность рабочей базы и чтения служебных данных.'],
  ['storage', 'Хранилище отчётов', 'Проверка записи, чтения и свободного места для файлов.'],
  ['refresh', 'Обновление данных Vzljot', 'Состояние планового обновления полного реестра и показаний пилотных приборов.'],
  ['exports', 'Формирование отчётов', 'Свежесть наблюдений за очередями; отсутствие зависших и просроченных заданий.'],
]
const LABELS = { up: 'Доступен', degraded: 'Частичные неполадки', down: 'Недоступен', unknown: 'Нет данных', disabled: 'Отключён' }
const dateLabel = value => new Date(value).toLocaleDateString('ru-RU', { day: 'numeric', month: 'short', timeZone: 'UTC' })
export function totals(days, key) {
  return days.reduce((all, day) => {
    all.expected += day.expected
    for (const state of Object.keys(LABELS)) all[state] += day.counts[key][state]
    return all
  }, { expected: 0, up: 0, degraded: 0, down: 0, unknown: 0, disabled: 0 })
}
export function percentage(numerator, denominator) {
  if (!denominator) return '—'
  const value = numerator === denominator ? 100 : Math.min(99.99, numerator / denominator * 100)
  return `${value.toLocaleString('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}%`
}
export function dayState(counts) {
  return counts.down ? 'down' : counts.degraded ? 'degraded' : counts.unknown ? 'unknown' : counts.up ? 'up' : 'disabled'
}
export function fresh(document, now = Date.now()) {
  const age = (now - Date.parse(document.generatedAt)) / 1000
  return Number.isFinite(age) && age >= -30 && age < 180
}
export function validate(document) {
  if (!document || document.version !== 1 || !Number.isFinite(Date.parse(document.generatedAt)) ||
      !Array.isArray(document.days) || document.days.length !== 90 || !document.current ||
      COMPONENTS.some(([key]) => !Object.hasOwn(LABELS, document.current[key]))) throw new Error('Invalid status feed')
  let previous = ''
  for (const day of document.days) {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(day.date) || day.date <= previous || !Number.isInteger(day.expected) || day.expected < 1 || day.expected > 1440) throw new Error('Invalid day')
    previous = day.date
    for (const [key] of COMPONENTS) {
      const counts = day.counts?.[key]
      if (!counts || Object.keys(LABELS).some(state => !Number.isInteger(counts[state]) || counts[state] < 0) || Object.values(counts).reduce((a, b) => a + b, 0) !== day.expected) throw new Error('Invalid counts')
    }
  }
  return document
}

export function start(page = window.document) {
  let data = null
  let failed = false
  let period = 30
  let request = null
  let generation = 0
  let timer
  let disposed = false
  const byId = id => page.getElementById(id)
  const node = (tag, className, text) => {
    const element = page.createElement(tag)
    if (className) element.className = className
    if (text !== undefined) element.textContent = text
    return element
  }
  function render() {
    const isFresh = data && !failed && fresh(data)
    const state = isFresh ? data.current.overall : 'unknown'
    byId('banner').className = `banner ${state}`
    byId('banner-text').textContent = { up: 'Все системы работают штатно', degraded: 'Некоторые компоненты работают с перебоями', down: 'Сервис временно недоступен', unknown: 'Нет свежих данных о состоянии' }[state]
    byId('updated').textContent = data ? `${isFresh ? 'Проверено' : 'Последние данные'}: ${new Date(data.generatedAt).toLocaleString('ru-RU', { timeZone: 'Europe/Moscow' })} МСК · обновление каждые 30 с` : 'Мониторинг пока недоступен · повторим проверку автоматически'
    if (data?.historyStartedAt) byId('history-start').textContent = `Доступная история начинается ${dateLabel(data.historyStartedAt)}. Наблюдения хранятся 90 дней; проверки не гарантируют доступность между замерами.`
    const cards = COMPONENTS.map(([key, name, note]) => {
      const current = isFresh ? data.current[key] : 'unknown'
      const days = data ? data.days.slice(-period) : []
      const sum = totals(days, key)
      const known = sum.up + sum.degraded + sum.down
      const card = node('article', `component ${key}`)
      const heading = node('div', 'component-heading')
      heading.append(node('h3', '', name))
      const badge = node('span', `state-label ${current}`)
      const dot = node('span', 'signal'); dot.setAttribute('aria-hidden', 'true')
      badge.append(dot, page.createTextNode(LABELS[current])); heading.append(badge)
      const uptime = node('div', 'uptime-row')
      uptime.append(node('span', 'uptime', percentage(sum.up, known)), node('span', 'uptime-caption', `за ${period} дней · покрытие ${percentage(known, sum.expected)} · ${known.toLocaleString('ru-RU')} проверок`))
      const timeline = node('div', 'timeline')
      timeline.setAttribute('role', 'group'); timeline.setAttribute('aria-label', `${name}: история по дням`)
      const detail = node('p', 'day-detail', days.length ? 'Выберите день, чтобы увидеть результаты проверок.' : 'История появится после начала мониторинга.')
      detail.id = `detail-${key}`
      days.forEach(day => {
        const counts = day.counts[key]
        const state = dayState(counts)
        const text = `${dateLabel(day.date)}: успешно ${counts.up}, с неполадками ${counts.degraded}, недоступен ${counts.down}, нет данных ${counts.unknown}, отключён ${counts.disabled}.`
        const bar = node('button', `day ${state}`)
        bar.type = 'button'; bar.title = text; bar.setAttribute('aria-label', text)
        bar.setAttribute('aria-pressed', 'false'); bar.setAttribute('aria-describedby', detail.id)
        bar.addEventListener('click', () => {
          timeline.querySelectorAll('button').forEach(button => button.setAttribute('aria-pressed', String(button === bar)))
          detail.textContent = text
        })
        timeline.append(bar)
      })
      const axis = node('div', 'timeline-axis')
      axis.append(node('span', '', days.length ? dateLabel(days[0].date) : `${period} дней назад`), node('span', '', 'Сегодня'))
      card.append(heading, node('p', 'component-note', note), uptime, timeline, axis, detail)
      return card
    })
    byId('components').replaceChildren(...cards)
    byId('components').setAttribute('aria-busy', 'false')
  }
  async function refresh() {
    clearTimeout(timer)
    request?.abort()
    const controller = new AbortController()
    request = controller
    const ownGeneration = ++generation
    byId('refresh').disabled = true
    const timeout = setTimeout(() => controller.abort(), 8000)
    try {
      const response = await fetch('/status/summary.json', { cache: 'no-store', credentials: 'omit', signal: controller.signal })
      if (!response.ok) throw new Error('Status unavailable')
      const value = validate(await response.json())
      if (disposed || ownGeneration !== generation) return
      data = value; failed = false
    } catch {
      if (disposed || ownGeneration !== generation) return
      failed = true
    } finally {
      clearTimeout(timeout)
      if (!disposed && ownGeneration === generation) {
        render(); byId('refresh').disabled = false
        timer = setTimeout(refresh, 30000)
      }
    }
  }
  page.querySelectorAll('[data-period]').forEach(button => button.addEventListener('click', () => {
    period = Number(button.dataset.period)
    page.querySelectorAll('[data-period]').forEach(item => item.setAttribute('aria-pressed', String(item === button)))
    render()
  }))
  byId('refresh').addEventListener('click', refresh)
  const clock = setInterval(() => { if (data && !fresh(data)) render() }, 10000)
  void refresh()
  return () => { disposed = true; generation++; request?.abort(); clearTimeout(timer); clearInterval(clock) }
}
if (typeof document !== 'undefined' && document.getElementById('components')) start()

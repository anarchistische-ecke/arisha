import { test, expect, type Page } from '@playwright/test'
import { createHash } from 'node:crypto'

const username = process.env.E2E_USERNAME!
const password = process.env.E2E_PASSWORD!

async function login(page: Page, value = password) {
  await page.goto('/')
  await page.getByLabel('Логин', { exact: true }).fill(username)
  await page.getByLabel('Пароль', { exact: true }).fill(value)
  await expect(page.getByRole('button', { name: 'Войти', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
}

async function openReassignmentPreview(page: Page) {
  await page.keyboard.press('Control+k')
  const search = page.getByRole('textbox', { name: 'Глобальный поиск', exact: true })
  await search.fill('1102')
  await page.getByRole('region', { name: 'Результаты глобального поиска' })
    .getByRole('region', { name: 'Приборы', exact: true }).getByRole('button').click()
  const device = page.getByRole('dialog', { name: 'Карточка прибора' })
  await device.getByText('Предпросмотр переназначения', { exact: true }).click()
  const preview = device.getByRole('region', { name: 'Переназначение прибора' })
  return preview
}

async function fillReassignmentPreview(preview: Awaited<ReturnType<typeof openReassignmentPreview>>) {
  await preview.getByLabel('Поиск проверенного УУТЭ').fill('Казакова')
  await preview.getByRole('button', { name: 'Найти УУТЭ' }).click()
  const destination = preview.getByRole('combobox', { name: 'УУТЭ назначения', exact: true })
  await expect(destination.locator('option')).toHaveCount(2)
  await destination.selectOption('70000000-0000-0000-0000-000000000001')
  await preview.getByLabel('Действует с (местное время)', { exact: true }).fill('2026-12-01T15:00')
  await preview.getByLabel('Причина переназначения').fill('Проверено размещение прибора')
}

test.describe.serial('real backend authentication', () => {
  test('opens public status from login and treats absent history as unknown', async ({ page }) => {
    await page.goto('/')
    await page.getByRole('link', { name: /Сервис доступен/ }).click()
    await expect(page.getByRole('heading', { name: 'Всё под наблюдением.' })).toBeVisible()
    await expect(page.getByText('Нет свежих данных о состоянии')).toBeVisible()
    await expect(page.getByRole('heading', { name: 'Хранилище отчётов' })).toBeVisible()
    await page.getByRole('button', { name: '7 дней', exact: true }).click()
    await expect(page.getByRole('button', { name: '7 дней', exact: true })).toHaveAttribute('aria-pressed', 'true')
    expect((await page.request.get('/api/v1/devices')).status()).toBe(401)
  })

  test('rejects incorrect credentials', async ({ page }) => {
    await login(page, 'deliberately-incorrect-password')
    await expect(page.getByRole('alert')).toContainText('Неверный логин или пароль.')
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
  })

  test('denies direct API requests before rotation and permits logout', async ({ page }) => {
    await login(page)
    await expect(page.getByRole('heading', { name: 'Смените временный пароль' })).toBeVisible()
    const response = await page.request.get('/api/v1/devices')
    expect(response.status()).toBe(403)
    expect((await response.json()).code).toBe('PASSWORD_CHANGE_REQUIRED')
    const admin = await page.request.get('/api/v1/administration/integration-health')
    expect(admin.status()).toBe(403)
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/devices')).status()).toBe(401)
  })

  test('rotates password, enters workspace and logs out', async ({ page, context }) => {
    await login(page)
    await expect(page.getByRole('heading', { name: 'Смените временный пароль' })).toBeVisible()
    const oldCookie = (await context.cookies()).find(c => c.name === 'VZLJOT_SESSION')!
    expect(oldCookie.httpOnly).toBe(true)
    expect(oldCookie.sameSite).toBe('Lax')
    await page.getByLabel('Текущий пароль', { exact: true }).fill(password)
    await page.getByLabel('Новый пароль', { exact: true }).fill('123456789012')
    await page.getByLabel('Повторите новый пароль', { exact: true }).fill('123456789012')
    await page.getByRole('button', { name: 'Сохранить и продолжить' }).click()
    await expect(page.getByRole('alert')).toContainText('списке распространённых или скомпрометированных')
    expect((await context.cookies()).find(c => c.name === 'VZLJOT_SESSION')!.value).toBe(oldCookie.value)
    expect((await page.request.get('/api/v1/devices')).status()).toBe(403)
    await page.getByLabel('Новый пароль', { exact: true }).fill(password + '-changed')
    await page.getByLabel('Повторите новый пароль', { exact: true }).fill(password + '-changed')
    await page.getByRole('button', { name: 'Сохранить и продолжить' }).click()
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const cookie = (await context.cookies()).find(c => c.name === 'VZLJOT_SESSION')!
    expect(cookie.value).not.toBe(oldCookie.value)
    expect((await page.request.get('/api/v1/devices')).status()).toBe(200)
    await page.getByRole('button', { name: /Состояние интеграций:/ }).click()
    await expect(page.getByRole('heading', { name: 'Пилотные показания: СПТ940' })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Обновить пилотные показания' })).toBeDisabled()
    await page.getByRole('button', { name: 'Найти приборы СПТ940' }).click()
    await expect(page.getByRole('alert')).toContainText('Подключение Vzljot отключено.')
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/devices')).status()).toBe(401)
  })

  test('shows independent FULL and reading refresh states and preserves unknown evidence', async ({ page }, testInfo) => {
    let stage: 'healthy' | 'failed' | 'unknown' | 'paused' = 'healthy'
    // Presentation fixture only. Authentication and the underlying health request
    // use the real disposable backend; no source settings or business rows change.
    await page.route('**/api/v1/integration-health', async route => {
      if (stage === 'unknown') { await route.abort('failed'); return }
      const response = await route.fetch()
      const base = await response.json()
      const full = { code: 'FULL_INVENTORY', mode: stage === 'paused' ? 'MANUAL' : 'AUTOMATIC',
        state: stage === 'failed' ? 'UNAVAILABLE' : stage === 'paused' ? 'DEGRADED' : 'HEALTHY',
        reasonCode: stage === 'failed' ? 'FULL_REFRESH_FAILED' : stage === 'paused' ? 'FULL_PAUSED' : 'FULL_SNAPSHOT_CURRENT',
        monitoredInstallations: 2, sourceAgeSeconds: 45, staleAfterSeconds: 180 }
      const readings = { code: 'PILOT_READINGS', mode: 'AUTOMATIC', state: 'HEALTHY', reasonCode: 'PILOT_AUTOMATIC_CURRENT',
        monitoredInstallations: 1, sourceAgeSeconds: 100, staleAfterSeconds: 300 }
      await route.fulfill({ response, json: { ...base, checkedAt: new Date().toISOString(), state: full.state,
        connectors: [{ code: 'VZLJOT_READ', state: full.state, reasonCode: full.reasonCode }, ...base.connectors.slice(1)],
        refreshes: [full, readings] } })
    })
    await page.setViewportSize({ width: 1280, height: 1000 })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: /Состояние интеграций:/ }).click()
    const full = page.getByRole('article', { name: 'Полный реестр Vzljot' })
    const readings = page.getByRole('article', { name: 'Пилотные показания СПТ940' })
    await expect(full.getByText('Работает', { exact: true })).toBeVisible()
    await expect(full.getByText('3 мин', { exact: true })).toBeVisible()
    await expect(readings.getByText('5 мин', { exact: true })).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('staff-refresh-health-desktop.png'), fullPage: true })
    stage = 'failed'
    await page.getByRole('button', { name: 'Обновить состояние', exact: true }).click()
    await expect(full.getByText('Недоступно', { exact: true })).toBeVisible()
    await expect(readings.getByText('Работает', { exact: true })).toBeVisible()
    stage = 'unknown'
    await page.getByRole('button', { name: 'Обновить состояние', exact: true }).click()
    await expect(page.getByRole('alert')).toContainText('Ниже показан последний полученный ответ')
    stage = 'paused'
    await page.getByRole('button', { name: 'Обновить состояние', exact: true }).click()
    await expect(full.getByText('Ручное обновление', { exact: true })).toBeVisible()
    await expect(page.getByRole('alert')).toHaveCount(0)
    await page.setViewportSize({ width: 390, height: 844 })
    await expect(full.getByText('Требует внимания', { exact: true })).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true)
    await page.screenshot({ path: testInfo.outputPath('staff-refresh-health-mobile.png'), fullPage: true })
  })

  test('opens real history and compares saved-view changes through the browser', async ({ page, context }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const csrf = (await context.cookies()).find(c => c.name === 'XSRF-TOKEN')!.value
    const created = await page.request.post('/api/v1/saved-views', {
      headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf) },
      data: { name: 'Browser history before', resourceType: 'DEVICES', configuration: {} },
    })
    expect(created.status()).toBe(201)
    const view = await created.json()
    expect((await page.request.put('/api/v1/saved-views/' + view.id, {
      headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf) },
      data: { name: 'Browser history after', resourceType: 'DEVICES', configuration: {}, version: view.version },
    })).status()).toBe(200)
    await page.getByRole('button', { name: 'Вся история →' }).click()
    await expect(page.getByRole('heading', { name: 'История', exact: true })).toBeVisible()
    await page.getByRole('combobox', { name: 'Изменённое поле', exact: true }).selectOption('name')
    await page.getByRole('button', { name: 'Применить', exact: true }).click()
    const updated = page.locator('.history-event').filter({ has: page.getByRole('heading', { name: 'Представление изменено' }) })
    await updated.getByText('Подробнее', { exact: true }).click()
    await expect(updated.getByRole('cell', { name: 'Browser history before', exact: true })).toBeVisible()
    await expect(updated.getByRole('cell', { name: 'Browser history after', exact: true })).toBeVisible()
    await expect(updated.getByText('Точное время', { exact: true })).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('history.png'), fullPage: true })
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/history')).status()).toBe(401)
  })
  test('opens the nonmodal jobs tray, filters authoritative results and returns focus', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const trigger = page.getByRole('button', { name: 'Фоновые задания', exact: true })
    await trigger.click()
    const tray = page.getByRole('region', { name: 'Фоновые задания', exact: true })
    await expect(tray.getByText('Активных заданий: 0', { exact: true })).toBeVisible()
    await tray.getByRole('combobox', { name: 'Чьи задания', exact: true }).selectOption('all')
    await tray.getByRole('combobox', { name: 'Состояние задания', exact: true }).selectOption('ACTIVE')
    await expect(tray.getByText('Заданий по выбранным условиям нет.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Вся история →', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'История', exact: true })).toBeVisible()
    await expect(tray).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('jobs-tray.png'), fullPage: true })
    await page.keyboard.press('Escape')
    await expect(tray).not.toBeVisible()
    await expect(trigger).toBeFocused()
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/jobs')).status()).toBe(401)
  })

  test('searches grouped inventory and opens canonical details by keyboard', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    await page.keyboard.press('Control+k')
    const input = page.getByRole('textbox', { name: 'Глобальный поиск', exact: true })
    await expect(input).toBeFocused()
    await input.fill('Казакова')
    const results = page.getByRole('region', { name: 'Результаты глобального поиска' })
    await expect(results.getByRole('region', { name: 'Проверенные УУТЭ' }).getByRole('button')).toHaveCount(1)
    await page.screenshot({ path: testInfo.outputPath('global-search.png'), fullPage: true })
    await results.getByRole('region', { name: 'Адреса', exact: true }).getByRole('button').press('Enter')
    await expect(page.getByRole('heading', { name: 'Карточка адреса', exact: true })).toBeVisible()
    await expect(page.getByText('Address 101', { exact: true })).toBeVisible()
    await expect(page.getByText('Узел не означает проверенную бизнес-привязку УУТЭ.')).toBeVisible()
    await input.fill('1102')
    await results.getByRole('region', { name: 'Приборы', exact: true }).getByRole('button').click()
    const device = page.getByRole('dialog', { name: 'Карточка прибора' })
    await expect(device.getByText('Equip 1102', { exact: true })).toBeVisible()
    await device.getByRole('button', { name: 'Закрыть', exact: true }).click()
    await input.focus()
    await results.getByRole('region', { name: 'Приборы', exact: true }).getByRole('button').click()
    await expect(device.getByText('Equip 1102', { exact: true })).toBeVisible()
    await device.getByRole('button', { name: 'Закрыть', exact: true }).click()
    await input.fill('Казакова')
    await results.getByRole('region', { name: 'Проверенные УУТЭ' }).getByRole('button').click()
    await expect(page.getByRole('dialog', { name: 'Карточка УУТЭ' })).toBeVisible()
    await page.getByRole('button', { name: 'Закрыть', exact: true }).click()
    await input.fill('%_')
    await expect(results.getByRole('status')).toHaveText('Найдено в показанных группах: 0')
    await page.keyboard.press('Escape')
    await expect(results).not.toBeVisible()
    await expect(input).toBeFocused()
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/search?q=1102')).status()).toBe(401)
  })

  test('previews reassignment without changing the device attachments', async ({ page }) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const id = '50000000-0000-0000-0000-000000000002'
    const before = await (await page.request.get('/api/v1/devices/' + id)).json()
    const preview = await openReassignmentPreview(page)
    await fillReassignmentPreview(preview)
    await preview.getByRole('button', { name: 'Сформировать предварительный просмотр' }).click()
    await expect(preview.getByRole('status')).toHaveText('Перед переназначением требуется проверка зависимостей во Взлёт.')
    await expect(preview.getByText('Сохраняемая привязка NodeEquip 902.')).toBeVisible()
    await expect(preview.getByText(/NodeEquip 904/)).toBeVisible()
    await expect(preview.getByText(/Применение переназначения отключено/)).toBeVisible()
    const csrf = (await page.context().cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')
    const disabled = await page.request.post('/api/v1/devices/' + id + '/reassignment-confirm', {
      headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf?.value ?? ''), 'Idempotency-Key': 'disabled-reassignment' },
      data: { destinationId: '70000000-0000-0000-0000-000000000001', effectiveAt: '2026-12-01T12:00:00Z',
        reason: 'Reviewed destination', previewSha256: '0'.repeat(64) },
    })
    expect(disabled.status()).toBe(503)
    expect((await disabled.json()).code).toBe('REASSIGNMENT_WRITE_DISABLED')
    await page.route(`**/api/v1/devices/${id}/reassignment-preview`, async route => {
      const response = await route.fetch()
      const evidence = await response.json()
      await route.fulfill({ response, json: { ...evidence, state: 'BLOCKED_BY_PARAMETER',
        parameterEvidence: 'SOURCE_VERIFIED', sourceCheckedAt: '2026-12-01T12:00:00Z',
        blockingParameterLinks: evidence.removedAttachments } })
    })
    await preview.getByRole('button', { name: 'Сформировать предварительный просмотр' }).click()
    await expect(preview.getByRole('status')).toHaveText('Удаление прежней привязки заблокировано параметром схемы.')
    await expect(preview.getByText('Параметры схем во Взлёт ссылаются на NodeEquip 904.')).toBeVisible()
    expect(await (await page.request.get('/api/v1/devices/' + id)).json()).toEqual(before)
  })

  test('retries a lost reassignment confirmation and reopens the owner receipt', async ({ page }) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const id = '50000000-0000-0000-0000-000000000002'
    const before = await (await page.request.get('/api/v1/devices/' + id)).json()
    const preview = await openReassignmentPreview(page)
    await fillReassignmentPreview(preview)
    const previewSha256 = 'a'.repeat(64)
    await page.route(`**/api/v1/devices/${id}/reassignment-preview`, async route => {
      const response = await route.fetch()
      const evidence = await response.json()
      await route.fulfill({ response, json: { ...evidence, state: 'SOURCE_DEPENDENCIES_CHECKED',
        parameterEvidence: 'SOURCE_VERIFIED', sourceCheckedAt: '2026-12-01T12:00:00Z',
        confirmationAvailable: true, previewSha256 } })
    })
    const receiptId = 'f710ce2e-5661-4e51-9a4c-d81f2aef69cc'
    const seen: { key: string | undefined; proof: string }[] = []
    const receipt = {
      id: receiptId, deviceId: id, previewSha256, reauthenticatedAt: '2026-12-01T12:00:00Z',
      confirmedAt: '2026-12-01T12:00:01Z', state: 'PENDING', outcome: null, finishedAt: null, reviewedAt: null, changeEventId: null, publication: null,
    }
    await page.route(`**/api/v1/devices/${id}/reassignment-confirm`, async route => {
      const data = route.request().postDataJSON()
      expect(data).toMatchObject({ previewSha256, destinationId: '70000000-0000-0000-0000-000000000001',
        reason: 'Проверено размещение прибора' })
      expect(data).not.toHaveProperty('password')
      seen.push({ key: route.request().headers()['idempotency-key'], proof: data.reauthenticationProof })
      if (seen.length === 1) await route.abort()
      else await route.fulfill({ status: 201, json: receipt })
    })
    const succeeded = { ...receipt, state: 'SUCCEEDED', outcome: 'APPLIED', finishedAt: '2026-12-01T12:00:02Z',
      changeEventId: 'd34de6a8-a93f-4fb2-be15-0bf35a7d873c' }
    let observations = 0
    await page.route(`**/api/v1/devices/${id}/reassignment-commands/${receiptId}`, route => {
      observations++
      return route.fulfill({ json: { ...succeeded, publication: observations === 1
        ? { state: 'PENDING', generation: null, observedAt: null }
        : { state: 'DIFFERENT', generation: 4, observedAt: '2026-12-01T12:00:03Z' } } })
    })
    await page.route(`**/api/v1/devices/${id}/reassignment-commands`, route => route.fulfill({
      json: { items: [{ ...succeeded, publication: {
        state: 'PUBLISHED', generation: 5, observedAt: '2026-12-01T12:00:05Z',
      } }] },
    }))
    await preview.getByRole('button', { name: 'Сформировать предварительный просмотр' }).click()
    const passwordInput = preview.getByLabel('Текущий пароль')
    await passwordInput.fill(password + '-changed')
    await preview.getByRole('button', { name: 'Подтвердить и поставить в очередь' }).click()
    await expect(preview.getByRole('alert')).toContainText('Ответ на подтверждение не получен')
    await expect(passwordInput).toHaveValue('')
    await passwordInput.fill(password + '-changed')
    await preview.getByRole('button', { name: 'Повторить подтверждение' }).click()
    await expect(preview.getByText('Команда поставлена в очередь.')).toBeVisible()
    expect(seen).toHaveLength(2)
    expect(seen[0].key).toBeTruthy()
    expect(seen[1].key).toBe(seen[0].key)
    expect(seen[1].proof).not.toBe(seen[0].proof)
    await preview.getByRole('button', { name: 'Обновить статус' }).click()
    await expect(preview.getByText(/Переназначение проверено во Взлёт/)).toBeVisible()
    await expect(preview.getByText('Ожидается публикация привязки в реестре.')).toBeVisible()
    await preview.getByRole('button', { name: 'Обновить статус' }).click()
    await expect(preview.getByText(/Свежий снимок реестра расходится/)).toBeVisible()
    expect(await (await page.request.get('/api/v1/devices/' + id)).json()).toEqual(before)
    const device = page.getByRole('dialog', { name: 'Карточка прибора' })
    const disclosure = device.getByText('Предпросмотр переназначения', { exact: true })
    await disclosure.click()
    await expect(passwordInput).toHaveCount(0)
    await disclosure.click()
    await preview.getByText('Мои команды переназначения', { exact: true }).click()
    await expect(preview.getByText(receiptId, { exact: true })).toBeVisible()
    await expect(preview.getByText(/Подтверждённая привязка опубликована в реестре/)).toBeVisible()
    await expect(preview.getByText(/Переназначение проверено во Взлёт/)).toBeVisible()
  })

  test('navigates both registries by cell and returns from modal details with selection intact', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1100, height: 800 })
    await login(page, password + '-changed')
    for (const [navigation, tableName, detailName] of [
      ['Приборы', 'Реестр приборов', 'Карточка прибора'],
      ['Адреса и УУТЭ', 'Реестр УУТЭ', 'Карточка УУТЭ'],
    ]) {
      await page.getByRole('button', { name: navigation, exact: true }).click()
      const table = page.getByRole('table', { name: tableName })
      const rows = table.locator('tbody tr[data-record-id]')
      await expect(rows.first()).toBeVisible()
      const identity = rows.first().locator('td[data-column=identity]')
      await identity.focus()
      await page.keyboard.press('ArrowRight')
      const nextColumn = tableName === 'Реестр УУТЭ' ? 5 : 2
      const next = rows.first().locator('td').nth(nextColumn)
      await expect(next).toBeFocused()
      await page.keyboard.press('ArrowDown')
      await expect(rows.nth(1).locator('td').nth(nextColumn)).toBeFocused()
      await page.keyboard.press('ArrowUp')
      await page.keyboard.press('Space')
      await expect(rows.first().getByRole('checkbox')).toBeChecked()
      await page.keyboard.press('Enter')
      const dialog = page.getByRole('dialog', { name: detailName })
      const close = dialog.getByRole('button', { name: 'Закрыть', exact: true })
      await expect(close).toBeFocused()
      await page.keyboard.press('Shift+Tab')
      expect(await dialog.evaluate(element => element.contains(document.activeElement))).toBe(true)
      await page.screenshot({ path: testInfo.outputPath(tableName + '-detail.png'), fullPage: true })
      const tableElement = page.locator(`table[aria-label="${tableName}"]`)
      await page.setViewportSize({ width: 390, height: 844 })
      await expect(tableElement).toHaveCount(0)
      await page.setViewportSize({ width: 1100, height: 800 })
      await expect(tableElement).toHaveCount(1)
      await expect(dialog).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(dialog).not.toBeVisible()
      await expect(next).toBeFocused()
      await expect(rows.first().getByRole('checkbox')).toBeChecked()
      // Native checkbox Space toggles once and never opens a detail.
      await rows.first().getByRole('checkbox').focus()
      await page.keyboard.press('Space')
      await expect(rows.first().getByRole('checkbox')).not.toBeChecked()
      await expect(dialog).not.toBeVisible()
    }
  })

  test('scrolls a full fixture page and preserves the workspace through readings', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1100, height: 800 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const response = await page.request.get('/api/v1/devices?limit=50')
    expect(response.status()).toBe(200)
    const source = await response.json()
    const real = source.items[0]
    // Browser-only long-page fixture. Its real row still opens the actual
    // disposable backend detail. No production data or fixture writes.
    const items = Array.from({ length: 50 }, (_, index) => index === 35 ? real : {
      ...real, id: `90000000-0000-0000-0000-${String(index).padStart(12, '0')}`, name: `Keyboard fixture ${index}`,
    })
    await page.route('**/api/v1/devices?*', route => route.fulfill({ json: { ...source, items, nextCursor: null, totalEstimate: 50 } }))
    await page.getByRole('button', { name: 'Приборы', exact: true }).click()
    await page.getByRole('combobox', { name: 'Размещение', exact: true }).selectOption('true')
    await page.getByRole('combobox', { name: 'Порядок названий', exact: true }).selectOption('desc')
    const table = page.getByRole('table', { name: 'Реестр приборов' })
    const viewport = table.locator('..')
    const rows = table.locator('tbody tr[data-record-id]')
    await expect(rows).toHaveCount(50)
    await rows.first().locator('td[data-column=identity]').focus()
    await page.keyboard.press('PageDown')
    const position = await table.evaluate(() => (document.activeElement as HTMLTableCellElement).parentElement!.getAttribute('data-record-id'))
    expect(position).not.toBe(items[0].id)
    expect(position).not.toBe(items[49].id)
    await page.keyboard.press('Control+End')
    await expect(rows.last().locator('td').last()).toBeFocused()
    expect(await viewport.evaluate(element => element.scrollTop)).toBeGreaterThan(0)
    expect(await viewport.evaluate(element => element.scrollLeft)).toBeGreaterThan(0)
    const frozen = await rows.last().locator('td[data-column=identity]').boundingBox()
    const bounds = await viewport.boundingBox()
    expect(Math.abs(frozen!.x - bounds!.x - 44)).toBeLessThan(2)
    const cell = table.locator(`tr[data-record-id="${real.id}"] td`).last()
    await cell.focus()
    await cell.evaluate(element => element.scrollIntoView({ block: 'nearest', inline: 'nearest' }))
    await page.keyboard.press('Space')
    const scroll = await viewport.evaluate(element => ({ left: element.scrollLeft, top: element.scrollTop }))
    let requests = 0
    page.on('request', request => { if (new URL(request.url()).pathname === '/api/v1/devices') requests++ })
    await page.keyboard.press('Enter')
    const dialog = page.getByRole('dialog', { name: 'Карточка прибора' })
    await dialog.getByRole('button', { name: 'Показания · график и таблица →' }).click()
    const back = page.getByRole('button', { name: '← К реестру приборов', exact: true })
    await expect(back).toBeFocused()
    await expect(table).not.toBeVisible()
    await back.click()
    await expect(cell).toBeFocused()
    await expect(cell).toHaveCSS('outline-width', '2px')
    await expect(table.locator(`tr[data-record-id="${real.id}"]`).getByRole('checkbox')).toBeChecked()
    expect(await viewport.evaluate(element => ({ left: element.scrollLeft, top: element.scrollTop }))).toEqual(scroll)
    await expect(page.getByRole('combobox', { name: 'Размещение', exact: true })).toHaveValue('true')
    await expect(page.getByRole('combobox', { name: 'Порядок названий', exact: true })).toHaveValue('desc')
    expect(requests).toBe(0)
    await page.screenshot({ path: testInfo.outputPath('registry-restored.png'), fullPage: true })
  })

  test('keeps search, jobs, navigation and selection reachable on phones', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await login(page, password + '-changed')
    const globalSearch = page.getByRole('textbox', { name: 'Глобальный поиск', exact: true })
    await expect(globalSearch).toBeVisible()
    await globalSearch.fill('1101')
    const results = page.getByRole('region', { name: 'Результаты глобального поиска', exact: true })
    await results.getByRole('region', { name: 'Приборы', exact: true }).getByRole('button').first().click()
    const inspector = page.getByRole('dialog', { name: 'Карточка прибора' })
    await expect(inspector).toBeVisible()
    await expect(inspector.getByRole('heading', { name: /Тепловычислитель/ })).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(inspector).not.toBeVisible()
    const jobsTrigger = page.getByRole('button', { name: 'Фоновые задания', exact: true })
    await jobsTrigger.click()
    const jobsTray = page.getByRole('region', { name: 'Фоновые задания', exact: true })
    await expect(jobsTray).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(jobsTray).not.toBeVisible()
    await expect(jobsTrigger).toBeFocused()
    const more = page.getByRole('button', { name: 'Ещё', exact: true })
    await more.click()
    const nav = page.getByRole('navigation', { name: 'Основная навигация' })
    const history = nav.getByRole('button', { name: 'История', exact: true })
    await expect(history).toBeVisible()
    await history.click()
    await expect(page.getByRole('heading', { name: 'История', exact: true })).toBeVisible()
    await expect(more).toHaveAttribute('aria-expanded', 'false')
    await expect(more).toBeFocused()
    await expect(history).not.toBeVisible()
    await nav.getByRole('button', { name: 'Приборы', exact: true }).click()
    const list = page.getByRole('region', { name: 'Реестр приборов' })
    const opener = list.getByRole('button', { name: 'Открыть карточку прибора: Тепловычислитель СПТ943', exact: true })
    await opener.click()
    await inspector.getByRole('button', { name: 'Показания · график и таблица →', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Показания', exact: true })).toBeVisible()
    await page.getByRole('button', { name: '← К реестру приборов', exact: true }).click()
    await expect(opener).toBeFocused()
    const name = /^Выбрать: Тепловычислитель СПТ943/
    const checkbox = list.getByRole('checkbox', { name })
    await checkbox.check()
    await expect(checkbox).toBeChecked()
    await page.getByRole('button', { name: 'Полная таблица', exact: true }).click()
    const table = page.getByRole('table', { name: 'Реестр приборов' })
    await expect(table.getByRole('checkbox', { name })).toBeChecked()
    for (const width of [390, 320]) {
      await page.setViewportSize({ width, height: 844 })
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth)).toBe(true)
    }
    await page.screenshot({ path: testInfo.outputPath('staff-shell-registry.png'), fullPage: true })
  })

  test('filters retained registries and restores saved verification filters', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: 'Приборы', exact: true }).click()
    await expect(page.getByRole('table', { name: 'Реестр приборов' })).toBeVisible()
    await page.getByText('Дополнительные фильтры', { exact: true }).click()
    await page.getByLabel('Поверка от', { exact: true }).fill('2028-10-14')
    await page.getByLabel('Поверка до', { exact: true }).fill('2028-10-14')
    await page.getByRole('textbox', { name: 'Тип прибора', exact: true }).fill('Тепловычислитель')
    const filtered = page.waitForResponse(r => r.url().includes('/api/v1/devices?') && r.url().includes('verificationFrom=') && !r.url().includes('export.xlsx'))
    await page.getByRole('button', { name: 'Применить фильтры', exact: true }).click()
    expect((await (await filtered).json()).totalEstimate).toBe(1)
    await expect(page.getByRole('button', { name: 'Открыть карточку прибора: Тепловычислитель СПТ943', exact: true })).toBeVisible()
    await page.getByText('Личные представления', { exact: true }).click()
    await page.getByLabel('Название представления', { exact: true }).fill('Browser verification range')
    await page.getByRole('button', { name: 'Сохранить как новое', exact: true }).click()
    await expect(page.getByText('Представление сохранено.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Сбросить фильтры', exact: true }).click()
    await expect(page.getByLabel('Поверка от', { exact: true })).toHaveValue('')
    await page.getByRole('button', { name: 'Применить', exact: true }).click()
    await expect(page.getByLabel('Поверка от', { exact: true })).toHaveValue('2028-10-14')
    await expect(page.getByLabel('Тип прибора', { exact: true })).toHaveValue('Тепловычислитель')
    const download = page.waitForEvent('download')
    await page.getByRole('button', { name: 'Скачать XLSX', exact: true }).click()
    expect((await download).suggestedFilename()).toMatch(/^devices-.*\.xlsx$/)
    await page.getByRole('button', { name: 'Удалить выбранное', exact: true }).click()
    await expect(page.getByText('Представление удалено.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Адреса и УУТЭ', exact: true }).click()
    await page.getByText('Дополнительные фильтры', { exact: true }).click()
    await page.getByRole('textbox', { name: 'ЖЭС', exact: true }).fill('ЖЭС №2')
    await page.getByRole('textbox', { name: 'РСО', exact: true }).fill('ГУП ТЭК СПб')
    const uutes = page.waitForResponse(r => r.url().includes('/api/v1/uutes?') && r.url().includes('zhes='))
    await page.getByRole('button', { name: 'Применить фильтры', exact: true }).click()
    expect((await (await uutes).json()).totalEstimate).toBe(1)
    await page.getByRole('combobox', { name: 'Состояние УУТЭ', exact: true }).selectOption('__UNSET__')
    await page.getByRole('combobox', { name: 'Неисправности', exact: true }).selectOption('NO_ACTIVE')
    await page.getByRole('combobox', { name: 'Сортировать УУТЭ по', exact: true }).selectOption('readiness')
    const workResults = () => page.waitForResponse(response => {
      const { pathname, searchParams } = new URL(response.url())
      return pathname === '/api/v1/uutes' && searchParams.get('sort') === 'readiness'
        && searchParams.get('issueState') === 'NO_ACTIVE' && searchParams.get('operationalState') === '__UNSET__'
    })
    const filteredUutes = workResults()
    await page.getByRole('button', { name: 'Применить фильтры', exact: true }).click()
    expect((await (await filteredUutes).json()).totalEstimate).toBe(1)
    await page.getByText('Личные представления', { exact: true }).click()
    await page.getByLabel('Название представления', { exact: true }).fill('Browser verification reference filters')
    await page.getByRole('button', { name: 'Сохранить как новое', exact: true }).click()
    await expect(page.getByText('Представление сохранено.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Сбросить фильтры', exact: true }).click()
    await expect(page.getByRole('combobox', { name: 'Состояние УУТЭ', exact: true })).toHaveValue('')
    await page.getByRole('combobox', { name: 'Сортировать УУТЭ по', exact: true }).selectOption('address')
    const appliedView = workResults()
    await page.getByRole('button', { name: 'Применить', exact: true }).click()
    await appliedView
    await expect(page.getByRole('combobox', { name: 'Состояние УУТЭ', exact: true })).toHaveValue('__UNSET__')
    await expect(page.getByRole('combobox', { name: 'Неисправности', exact: true })).toHaveValue('NO_ACTIVE')
    await expect(page.getByRole('combobox', { name: 'Сортировать УУТЭ по', exact: true })).toHaveValue('readiness')
    await page.getByRole('button', { name: 'Удалить выбранное', exact: true }).click()
    await expect(page.getByText('Представление удалено.', { exact: true })).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('reference-filters.png'), fullPage: true })
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
  })

  test('keeps the full Sheet identity frozen, restores groups and reaches fields in a narrow pane', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const response = await page.request.get('/api/v1/uutes?limit=50')
    expect(response.status()).toBe(200)
    const source = await response.json()
    const real = source.items[0]
    expect(real.reference).toBeDefined()
    const items = Array.from({ length: 50 }, (_, index) => index === 49 ? real : {
      ...real, id: `91000000-0000-0000-0000-${String(index).padStart(12, '0')}`, address: `Sheet fixture ${index}`,
    })
    await page.route('**/api/v1/uutes?*', route => route.fulfill({ json: { ...source, items, nextCursor: null, totalEstimate: 50 } }))
    await page.getByRole('button', { name: 'Адреса и УУТЭ', exact: true }).click()
    const table = page.getByRole('table', { name: 'Реестр УУТЭ' })
    const viewport = table.locator('..')
    const rows = table.locator('tbody tr[data-record-id]')
    await expect(rows).toHaveCount(50)
    await page.getByText('Группы столбцов', { exact: true }).click()
    for (const label of ['Справочные данные', 'Узел и схема', 'Источники и сопоставление'])
      await page.getByRole('button', { name: `Развернуть «${label}»`, exact: true }).click()
    await page.getByText('Личные представления', { exact: true }).click()
    const saved = page.getByRole('region', { name: 'Личные представления' })
    await saved.getByRole('textbox', { name: 'Название представления' }).fill('Browser Sheet layout')
    await saved.getByRole('button', { name: 'Сохранить как новое', exact: true }).click()
    await expect(saved.getByText('Представление сохранено.')).toBeVisible()
    await page.getByRole('button', { name: 'Вернуть вид «Как в Google Таблице»', exact: true }).click()
    await expect(table.getByRole('columnheader', { name: '№ договора', exact: true })).toHaveCount(0)
    await saved.getByRole('button', { name: 'Применить', exact: true }).click()
    await expect(table.getByRole('columnheader', { name: '№ договора', exact: true })).toBeVisible()
    await rows.first().locator('td[data-column=identity]').focus()
    await page.keyboard.press('Control+End')
    const last = rows.last().locator('td').last()
    await expect(last).toBeFocused()
    const bounds = (await viewport.boundingBox())!
    let left = bounds.x + 44
    for (const [id, width] of [['ordinal', 52], ['zhes', 76], ['rso', 100], ['identity', 250], ['uute', 110]] as const) {
      const frozen = (await rows.last().locator(`td[data-column=${id}]`).boundingBox())!
      expect(Math.abs(frozen.x - left)).toBeLessThan(2)
      left += width
    }
    const visible = (await last.boundingBox())!
    expect(visible.x).toBeGreaterThanOrEqual(left - 2)
    expect(visible.x + visible.width).toBeLessThanOrEqual(bounds.x + bounds.width + 2)
    expect(await viewport.evaluate(element => element.scrollTop)).toBeGreaterThan(0)
    await page.keyboard.press('Space')
    const scroll = await viewport.evaluate(element => ({ left: element.scrollLeft, top: element.scrollTop }))
    await page.keyboard.press('Enter')
    const dialog = page.getByRole('dialog', { name: 'Карточка УУТЭ' })
    await expect(dialog).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(last).toBeFocused()
    expect(await viewport.evaluate(element => ({ left: element.scrollLeft, top: element.scrollTop }))).toEqual(scroll)
    await expect(rows.last().getByRole('checkbox')).toBeChecked()
    await page.screenshot({ path: testInfo.outputPath('sheet-frozen-groups.png'), fullPage: true })
    await page.setViewportSize({ width: 640, height: 900 })
    await page.getByRole('button', { name: 'Полная таблица', exact: true }).click()
    for (const label of ['Сопоставление', 'Порядок адресов']) {
      const control = (await page.getByRole('combobox', { name: label, exact: true }).boundingBox())!
      expect(control.x).toBeGreaterThanOrEqual(0)
      expect(control.x + control.width).toBeLessThanOrEqual(640)
    }
    await rows.first().locator('td[data-column=identity]').focus()
    await page.keyboard.press('Control+End')
    await expect(last).toBeFocused()
    await expect(rows.last().locator('td[data-column=uute]')).toHaveCSS('position', 'static')
    const narrow = (await viewport.boundingBox())!
    const end = (await last.boundingBox())!
    expect(end.x).toBeGreaterThanOrEqual(narrow.x + 44 - 2)
    expect(end.x + end.width).toBeLessThanOrEqual(narrow.x + narrow.width + 2)
    await page.screenshot({ path: testInfo.outputPath('sheet-narrow-pane.png'), fullPage: true })
    await page.getByText('Настройки реестра', { exact: true }).click()
    await saved.getByRole('button', { name: 'Удалить выбранное', exact: true }).click()
    await expect(saved.getByText('Представление удалено.')).toBeVisible()
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
  })

  test('queues a real inventory snapshot and retries it after cancellation', async ({ page }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: 'Приборы', exact: true }).click()
    const table = page.getByRole('table', { name: 'Реестр приборов' })
    const first = table.locator('tbody tr[data-record-id]').first()
    await first.getByRole('checkbox').check()
    const response = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/inventory-export-jobs' && r.request().method() === 'POST')
    await page.getByRole('button', { name: 'Выбранные в очередь XLSX (1)', exact: true }).click()
    const created = await response
    expect(created.status()).toBe(202)
    const job = await created.json()
    expect(job.inputs.selectedCount).toBe(1)
    expect(job.inputs.deviceIds).toBeUndefined()
    expect(job.source.devices).toBeUndefined()
    await expect(page.getByText(/Экспорт поставлен в очередь · 1 приборов/)).toBeVisible()
    await page.getByRole('button', { name: 'Фоновые задания', exact: true }).click()
    const tray = page.getByRole('region', { name: 'Фоновые задания', exact: true })
    await tray.getByRole('combobox', { name: 'Тип задания', exact: true }).selectOption('inventory')
    await expect(tray.getByText('Реестр приборов · XLSX', { exact: true })).toBeVisible()
    await tray.getByRole('button', { name: 'Отменить', exact: true }).click()
    await expect(tray.getByText('Отменён', { exact: true })).toBeVisible()
    const retryResponse = page.waitForResponse(r => new URL(r.url()).pathname === `/api/v1/inventory-export-jobs/${job.id}/retry`)
    await tray.getByRole('button', { name: 'Повторить сохранённый снимок', exact: true }).click()
    const retried = await retryResponse
    expect(retried.status()).toBe(202)
    const copy = await retried.json()
    expect(copy.id).not.toBe(job.id)
    expect(copy.snapshotSha256).toBe(job.snapshotSha256)
    expect(copy.source.capturedAt).toBe(job.source.capturedAt)
    expect(copy.inputRetainUntil).toBe(job.inputRetainUntil)
    await tray.getByRole('combobox', { name: 'Состояние задания', exact: true }).selectOption('ACTIVE')
    await expect(tray.getByText('Активных заданий: 1', { exact: true })).toBeVisible()
    await tray.getByRole('button', { name: 'Отменить', exact: true }).click()
    await expect(tray.getByText('Активных заданий: 0', { exact: true })).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('inventory-export-queue.png'), fullPage: true })
  })

  test('opens protected operational monitoring with actual local aggregates', async ({ page }, testInfo) => {
    await login(page, password + '-changed')
    await page.getByRole('button', { name: 'Администрирование', exact: true }).click()
    const monitoring = page.getByRole('region', { name: 'Операционный мониторинг', exact: true })
    await expect(monitoring.getByRole('table', { name: 'Состояние очередей экспорта' })).toBeVisible()
    await expect(monitoring.getByText('HTTP-запросов с запуска', { exact: true })).toBeVisible()
    await monitoring.getByText('Доставка эксплуатационных сигналов', { exact: true }).click()
    await expect(monitoring.getByText(/Доставка отключена. Реальный получатель не настроен/)).toBeVisible()
    const current = await page.request.get('/api/v1/administration/operations/current')
    expect(current.status()).toBe(200)
    const value = await current.json()
    expect(value.jvm.heapUsedBytes.available).toBe(true)
    expect(value.jobs.inventory.queued).toBe(0)
    expect(JSON.stringify(value)).not.toContain('requestedBy')
    await monitoring.screenshot({ path: testInfo.outputPath('operational-monitoring.png') })
    await page.setViewportSize({ width: 960, height: 900 })
    await expect(monitoring.getByRole('table', { name: 'Состояние очередей экспорта' })).toBeVisible()
    expect(await monitoring.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true)
    await monitoring.screenshot({ path: testInfo.outputPath('operational-monitoring-narrow.png') })
  })

  test('reviews and resolves retained Sheet conflicts through the administrator workspace', async ({ page, context }, testInfo) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const eligible = await page.request.get('/api/v1/uutes?reviewState=REVIEWED&limit=2')
    expect(eligible.ok()).toBe(true)
    // Keep profile and history changes separate from the profile editor test.
    const binding = (await eligible.json()).items[1].id
    const profilePath = '/api/v1/uutes/' + binding + '/operational-profile'
    const beforeProfile = await page.request.get(profilePath)
    expect(beforeProfile.ok()).toBe(true)
    const profile = await beforeProfile.json()
    const csrf = decodeURIComponent((await context.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value)
    const payload = Array.from({ length: 11 }, (_, index) => [
      1, crypto.randomUUID(), crypto.randomUUID(), 'browser-verification-workbook', 0, binding, 'accessNotes',
      profile.version + 1, new Date().toISOString(), '', index + 2, 20, index === 0 ? '' : 'old',
      true, index === 0 ? '  =1+1  ' : 'Edit ' + index, 'EDIT_EVENT', 'BOUND',
    ])
    const inserted = await page.request.post('/api/v1/administration/sheets/shadow?firstLogRow=2', {
      headers: { 'X-XSRF-TOKEN': csrf }, data: payload,
    })
    expect(inserted.status()).toBe(200)
    expect((await inserted.json()).states.BASE_AHEAD).toBe(11)

    let requested = 0
    page.on('request', request => {
      if (request.url().includes('/sheets/shadow/conflicts')) requested++
    })
    await page.getByRole('button', { name: 'Администрирование', exact: true }).click()
    const review = page.getByRole('region', { name: 'Конфликты Google Таблиц' })
    const open = review.getByRole('button', { name: 'Открыть журнал' })
    await expect(open).toBeVisible()
    expect(requested).toBe(0)
    await open.click()
    const first = review.getByText(/Строка журнала 2 · УУТЭ · accessNotes/)
    await first.focus()
    await page.keyboard.press('Enter')
    await expect(review.getByRole('heading', { name: 'В приложении сейчас' })).toBeVisible()
    await expect(review.getByText('Пустая строка', { exact: true })).toBeVisible()
    expect(await review.locator('details[open] pre').first().textContent()).toBe('  =1+1  ')
    await review.scrollIntoViewIfNeeded()
    await review.screenshot({ path: testInfo.outputPath('sheet-conflict-review.png') })

    await review.getByRole('button', { name: 'Следующая' }).click()
    await expect(review.getByText(/Строка журнала 12 · УУТЭ/)).toBeVisible()
    await expect(review.getByRole('button', { name: 'Следующая' })).toBeDisabled()
    await review.getByRole('button', { name: 'Предыдущая' }).click()
    await expect(first).toBeVisible()
    expect(await (await page.request.get(profilePath)).json()).toEqual(profile)

    await first.click()
    const conflict = first.locator('..')
    await conflict.getByRole('button', { name: 'Принять решение' }).click()
    const choice = conflict.getByRole('combobox', { name: 'Решение', exact: true })
    await expect(choice.getByRole('option', { name: 'Принять значение таблицы' })).toHaveCount(0)
    await choice.selectOption('USE_CORRECTED')
    await conflict.getByLabel('Домофон и доступ').fill('  Reviewed access notes  ')
    const reason = conflict.getByLabel('Причина решения')
    await reason.fill('Compared with the staging evidence')
    const confirmed = conflict.getByRole('checkbox', { name: 'Я сверил значения перед сохранением' })
    const save = conflict.getByRole('button', { name: 'Сохранить решение' })
    await expect(save).toBeDisabled()
    await confirmed.check()

    const concurrent = await page.request.patch(profilePath, {
      headers: { 'X-XSRF-TOKEN': csrf, 'Idempotency-Key': 'browser-sheet-concurrent-' + crypto.randomUUID() },
      data: { expectedVersion: profile.version, changes: { accessNotes: 'Concurrent access notes' }, reason: 'Synthetic concurrent update' },
    })
    expect(concurrent.status()).toBe(200)
    await save.click()
    await expect(conflict.getByRole('alert')).toContainText('Данные изменились')
    await expect(reason).toHaveValue('Compared with the staging evidence')
    await conflict.getByRole('button', { name: 'Обновить сведения о конфликте' }).click()
    await expect(conflict.getByText('Concurrent access notes')).toBeVisible()
    await expect(conflict.getByLabel('Домофон и доступ')).toHaveValue('  Reviewed access notes  ')
    await expect(confirmed).not.toBeChecked()
    await expect(save).toBeDisabled()
    await confirmed.check()
    await save.click()
    await expect(conflict.getByText('Принято уточнённое значение')).toBeVisible()
    await expect(conflict.getByText('Reviewed access notes', { exact: true })).toBeVisible()
    await expect(conflict.getByRole('button', { name: 'Принять решение' })).toHaveCount(0)
    const finalProfile = await (await page.request.get(profilePath)).json()
    expect(finalProfile.version).toBe(profile.version + 2)
    expect(finalProfile.fields.accessNotes).toBe('  Reviewed access notes  ')
    await conflict.screenshot({ path: testInfo.outputPath('sheet-conflict-decision.png') })

    await review.getByRole('button', { name: 'Закрыть журнал' }).click()
    await expect(first).toHaveCount(0)
  })

  test('reviews a missed Sheet trigger and recovers a lost decision response', async ({ page, context }, testInfo) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const bindings = await page.request.get('/api/v1/uutes?reviewState=REVIEWED&limit=2')
    expect(bindings.status()).toBe(200)
    const binding = (await bindings.json()).items[1].id
    const profilePath = '/api/v1/uutes/' + binding + '/operational-profile'
    const before = await (await page.request.get(profilePath)).json()
    const csrf = decodeURIComponent((await context.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value)
    const literal = '  <b>staged literal</b>  '
    const sample = (version: number) => ({
      workbookId: 'browser-verification-workbook', tabId: 0, fieldCodes: ['accessNotes'],
      rows: [{ row: 12, recordId: binding, version, cells: { accessNotes: { stringValue: literal } } }],
    })
    await page.getByRole('button', { name: 'Администрирование', exact: true }).click()
    const journal = page.getByRole('region', { name: 'Конфликты Google Таблиц' })
    await journal.getByRole('button', { name: 'Открыть журнал' }).click()
    const review = journal.getByRole('region', { name: 'Правки без события' })
    const picker = review.getByLabel('Файл выборки Google Таблиц')
    const upload = (text: string) => picker.setInputFiles({
      name: 'staging-sample.json', mimeType: 'application/json', buffer: Buffer.from(text),
    })
    await upload('{')
    await expect(review.getByRole('alert')).toContainText('Неверный файл')
    await upload(JSON.stringify(sample(before.version)))
    await expect(review.getByRole('combobox', { name: 'Расхождение' })).toBeVisible()
    expect(await review.locator('pre').first().textContent()).toBe(literal)
    await expect(review.locator('pre b')).toHaveCount(0)

    const prepare = async () => {
      await review.getByRole('combobox', { name: 'Решение', exact: true }).selectOption('USE_SHEET')
      await review.getByLabel('Причина решения').fill('Verified the staged literal after intake.')
      const save = review.getByRole('button', { name: 'Сохранить решение', exact: true })
      await expect(save).toBeDisabled()
      await review.getByRole('checkbox', { name: 'Я сверил значения перед сохранением' }).check()
      return save
    }
    const staleSave = await prepare()
    const concurrent = await page.request.patch(profilePath, {
      headers: { 'X-XSRF-TOKEN': csrf, 'Idempotency-Key': 'missed-trigger-' + crypto.randomUUID() },
      data: { expectedVersion: before.version, changes: { accessNotes: 'Concurrent change' }, reason: 'Browser fixture' },
    })
    expect(concurrent.status()).toBe(200)
    await staleSave.click()
    await expect(review.getByRole('alert')).toContainText('Загрузите свежую выборку')
    await expect(staleSave).toBeDisabled()

    await upload(JSON.stringify(sample(before.version + 1)))
    await expect(review.getByText('Concurrent change', { exact: true })).toBeVisible()
    await review.screenshot({ path: testInfo.outputPath('sheet-detected-review.png') })
    const save = await prepare()
    const sent: string[] = []
    await page.route('**/api/v1/administration/sheets/shadow/detected-resolution', async route => {
      sent.push(route.request().postData()!)
      if (sent.length > 1) return route.continue()
      const committed = await route.fetch()
      expect(committed.status()).toBe(200)
      await route.abort()
    })
    await save.click()
    await review.getByRole('button', { name: 'Повторить сохранение решения' }).click()
    await expect(review.getByRole('status')).toContainText('Решение сохранено')
    expect(sent).toHaveLength(2)
    expect(sent[0]).toBe(sent[1])
    const after = await (await page.request.get(profilePath)).json()
    expect(after.version).toBe(before.version + 2)
    expect(after.fields.accessNotes).toBe(literal)
  })

  test('previews TGK01 reporting months and saves a schedule without automatic dispatch', async ({ page, context }) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    const profiles = page.getByRole('region', { name: 'Профили отчётов' })
    await expect(profiles.getByRole('heading', { name: 'TGK01 · версия 1' })).toBeVisible()
    await expect(profiles.getByText('Ожидается сверка с эталонными отчётами.')).toBeVisible()
    await profiles.getByText('Типы приборов и схемы по эталонному исходному коду').click()
    await expect(profiles.getByRole('row')).toHaveCount(19)
    const catalog = await page.request.get('/api/v1/report-profiles')
    expect(catalog.status()).toBe(200)
    const [profile] = await catalog.json()
    const profileResponse = await page.request.get('/api/v1/report-profiles/' + profile.id)
    expect(profileResponse.status()).toBe(200)
    expect(await profileResponse.json()).toEqual(profile)
    expect(profile.definition.combinations.filter(
      (item: { supportedByReference: boolean }) => item.supportedByReference,
    )).toHaveLength(16)

    const panel = page.getByRole('region', { name: 'Предпросмотр расписания TGK01' })
    await panel.getByLabel('День месяца').fill('31')
    await panel.getByLabel('Время запуска').fill('07:15')
    await panel.getByLabel('Часовой пояс').fill('Asia/Kathmandu')
    const response = page.waitForResponse(result => result.url().endsWith('/report-schedules/preview-periods'))
    await panel.getByRole('button', { name: 'Рассчитать даты запуска' }).click()
    const received = await response
    expect(received.status()).toBe(200)
    expect(received.headers()['cache-control']).toBe('no-store')
    const preview = await received.json()
    expect(preview.timeZone).toBe('Asia/Kathmandu')
    expect(preview.occurrences).toHaveLength(3)
    await expect(panel.getByRole('row')).toHaveCount(4)
    await expect(panel.getByRole('cell', { name: /07:15/ })).toHaveCount(3)

    let previousRun = Date.now() - 5000
    for (const run of preview.occurrences) {
      expect(Date.parse(run.runAt)).toBeGreaterThan(previousRun)
      previousRun = Date.parse(run.runAt)
      expect(run.runAt).toMatch(/T07:15:00\+05:45$/)
      expect(run.periodEndExclusive).toBe(run.runAt.slice(0, 7) + '-01')
      const monthEnd = new Date(run.periodEndExclusive + 'T00:00:00Z')
      const lastRunDay = new Date(Date.UTC(monthEnd.getUTCFullYear(), monthEnd.getUTCMonth() + 1, 0))
      expect(run.runAt.slice(0, 10)).toBe(lastRunDay.toISOString().slice(0, 10))
      monthEnd.setUTCMonth(monthEnd.getUTCMonth() - 1)
      expect(run.periodStart).toBe(monthEnd.toISOString().slice(0, 10))
    }

    const payload = { dayOfMonth: 1.5, runTime: '09:00', timeZone: 'Europe/Moscow' }
    const path = '/api/v1/report-schedules/preview-periods'
    expect((await page.request.post(path, { data: payload })).status()).toBe(403)
    const csrf = (await context.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value
    const invalid = await page.request.post(path, { data: payload, headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf) } })
    expect(invalid.status()).toBe(422)
    expect((await invalid.json()).code).toBe('INVALID_REPORT_SCHEDULE_DAY')

    await panel.getByLabel('Часовой пояс').fill('Mars/Olympus')
    await expect(panel.getByRole('table')).toHaveCount(0)
    await panel.getByRole('button', { name: 'Рассчитать даты запуска' }).click()
    await expect(panel.getByRole('alert')).toContainText('Укажите часовой пояс из базы IANA')

    await panel.getByLabel('Часовой пояс').fill('Asia/Kathmandu')
    await panel.getByLabel('Название расписания').fill('Месячная проверка TGK01')
    await panel.getByLabel('Приборы по ID').fill('1102')
    const save = panel.getByRole('button', { name: 'Сохранить расписание' })
    await expect(save).toBeDisabled()
    await panel.getByRole('button', { name: 'Рассчитать даты запуска' }).click()
    await save.click()
    const schedules = panel.getByRole('table', { name: 'Мои расписания TGK01' })
    const row = schedules.getByRole('row', { name: /Месячная проверка TGK01/ })
    await expect(row).toContainText('Выключено')
    await expect(row.getByRole('button', { name: 'Включить', exact: true })).toBeDisabled()
    await row.getByRole('button', { name: 'Изменить' }).click()
    await expect(panel.getByLabel('День месяца')).toHaveValue('31')
    await expect(panel.getByLabel('Приборы по ID')).toHaveValue('1102')
    await panel.getByLabel('Название расписания').fill('Обновлённое расписание TGK01')
    await panel.getByRole('button', { name: 'Рассчитать даты запуска' }).click()
    await save.click()
    await expect(schedules.getByRole('row', { name: /Обновлённое расписание TGK01/ })).toBeVisible()
  })

  test('submits a TGK01 comparison, follows its status and downloads individual results', async ({ page }, testInfo) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    const workspace = page.getByRole('region', { name: 'Сравнительные отчёты TGK01' })
    await expect(workspace.getByText('На этом сервере запуск сравнений отключён.')).toBeVisible()
    await expect(workspace.getByRole('button', { name: 'Запустить сравнение' })).toHaveCount(0)

    const runId = '9d94a26f-83e9-4ca7-b6d6-3be5a7638824'
    const cancelId = '1e73a60c-b5d4-4139-87d1-f37fb52f4d05'
    const profile = (await (await page.request.get('/api/v1/report-profiles')).json())[0]
    const queued = { id: runId, profileId: profile.id, state: 'QUEUED', totalItems: 2, queuedAt: '2026-11-30T10:00:00Z',
      inputsSha256: 'a'.repeat(64) }
    const artifact = { id: '7874ee96-3454-4ac7-8389-8a08674d7233', sizeBytes: 70, sha256: 'b'.repeat(64),
      retainUntil: new Date(Date.now() + 86400000).toISOString() }
    const partial = { ...queued, state: 'PARTIAL', artifact }
    const manifest = { runId, profileId: profile.id, inputsSha256: queued.inputsSha256, mode: 'COMPARISON',
      referenceCommit: profile.referenceCommit, start: '2026-10-01', endInclusive: '2026-10-31', settings: {},
      items: [
        { selectionId: 12, externalDeviceId: 1102, referenceFilename: 'Device.txt', archivePath: 'items/12.txt', rowCount: 1 },
        { selectionId: 13, externalDeviceId: 1103, referenceFilename: 'Unsupported.txt', errorCode: 'REPORT_ITEM_UNSUPPORTED_OR_INVALID' },
      ] }
    let cancelled = false
    let submitted = false
    let poll = 0
    let previousKey: string | undefined
    await page.route('**/api/v1/report-runs/availability', route => route.fulfill({ json: { comparisonEnabled: true } }))
    await page.route('**/api/v1/report-runs', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: [
          ...(submitted ? [++poll > 1 ? partial : queued] : []),
          { ...queued, id: cancelId, state: cancelled ? 'CANCELLED' : 'QUEUED' },
        ] })
        return
      }
      const key = route.request().headers()['idempotency-key']
      const payload = route.request().postDataJSON()
      expect(payload).toEqual({ profileId: profile.id, start: '2026-10-01', endInclusive: '2026-10-31',
        deviceIds: [1102, 1103], settings: { 'report.contract': 'Run fixture' } })
      expect(key).toBeTruthy()
      if (!previousKey) {
        previousKey = key
        await route.fulfill({ status: 503, json: { detail: 'Источник временно недоступен.' } })
        return
      }
      expect(key).toBe(previousKey)
      submitted = true
      await route.fulfill({ status: 202, json: queued })
    })
    await page.route(`**/api/v1/report-runs/${cancelId}/cancel`, async route => {
      cancelled = true
      await route.fulfill({ json: { ...queued, id: cancelId, state: 'CANCELLED' } })
    })
    await page.route(`**/api/v1/report-runs/${runId}/manifest`, route => route.fulfill({ json: manifest }))
    await page.route(`**/api/v1/report-runs/${runId}/items/12/download`, route =>
      route.fulfill({ contentType: 'text/plain', body: 'synthetic report\r\n' }))
    await page.route(`**/api/v1/report-runs/${runId}/download`, route =>
      route.fulfill({ contentType: 'application/zip', body: 'synthetic archive' }))

    await page.getByRole('button', { name: 'Обзор', exact: true }).click()
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    await workspace.getByRole('button', { name: 'Отменить', exact: true }).click()
    await expect(workspace.getByRole('cell', { name: 'Отменено' })).toBeVisible()
    await workspace.getByLabel('Начало периода').fill('2026-10-01')
    await workspace.getByLabel('Конец периода включительно').fill('2026-10-31')
    await workspace.getByLabel('Приборы по ID').fill('1102, 1103')
    await workspace.getByText('Необязательные настройки формата').click()
    await workspace.getByLabel('report.contract', { exact: true }).fill('Run fixture')
    const submit = workspace.getByRole('button', { name: 'Запустить сравнение' })
    await submit.click()
    await expect(workspace.getByRole('alert')).toContainText('Источник временно недоступен.')
    await submit.click()
    await expect(workspace.getByRole('cell', { name: 'Готово частично' })).toBeVisible()
    await workspace.getByRole('button', { name: 'Итоги', exact: true }).click()
    const result = workspace.getByRole('region', { name: 'Итоги сравнения TGK01' })
    await expect(result.getByText('Неподдерживаемый прибор или схема')).toBeVisible()
    const textDownload = page.waitForEvent('download')
    await result.getByRole('button', { name: /Скачать TXT прибора 1102/ }).click()
    expect((await textDownload).suggestedFilename()).toBe('tgk01-12.txt')
    const manifestDownload = page.waitForEvent('download')
    await result.getByRole('button', { name: 'Скачать манифест' }).click()
    expect((await manifestDownload).suggestedFilename()).toBe(`tgk01-${runId}-manifest.json`)
    const zipDownload = page.waitForEvent('download')
    await workspace.getByRole('button', { name: 'Скачать ZIP' }).click()
    expect((await zipDownload).suggestedFilename()).toBe(`tgk01-${runId}.zip`)

    await page.getByRole('button', { name: 'Обзор', exact: true }).click()
    const ownJobs = await page.request.get('/api/v1/report-runs/jobs?scope=mine&limit=25')
    expect(ownJobs.ok()).toBe(true)
    expect(await ownJobs.json()).toMatchObject({ items: [], activeCount: 0 })
    await page.route('**/api/v1/report-runs/jobs?**', route => route.fulfill({
      json: { items: [partial], activeCount: 0, nextCursor: null },
    }))
    await page.getByRole('button', { name: 'Фоновые задания' }).click()
    const jobs = page.getByRole('region', { name: 'Фоновые задания' })
    await jobs.getByLabel('Тип задания').selectOption('reports')
    await expect(jobs.getByText('Готово частично')).toBeVisible()
    const jobZip = page.waitForEvent('download')
    await jobs.getByRole('button', { name: 'Скачать ZIP' }).click()
    expect((await jobZip).suggestedFilename()).toBe(`tgk01-${runId}.zip`)
    await page.setViewportSize({ width: 390, height: 844 })
    expect(await jobs.evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1)
    await page.screenshot({ path: testInfo.outputPath('tgk-jobs-mobile.png') })
    await page.keyboard.press('Escape')
    await expect(jobs).toBeHidden()
  })

  test('preserves a verification review draft when source evidence is unavailable', async ({ page }) => {
    const commandId = '60000000-0000-0000-0000-000000000001'
    const deviceId = '50000000-0000-0000-0000-000000000001'
    const pending = { id: commandId, deviceId, row: 2, outcome: 'SOURCE_UNCERTAIN',
      confirmationId: '70000000-0000-0000-0000-000000000001', reviewRequiredAt: '2026-11-30T10:00:00Z' }
    let attempts = 0
    await page.route('**/api/v1/administration/verification-command-reviews', route =>
      route.fulfill({ json: attempts < 2 ? [pending] : [] }))
    await page.route(`**/api/v1/administration/verification-command-reviews/${commandId}`, async route => {
      const request = route.request().postDataJSON()
      expect(request.disposition).toBe('APPLIED')
      expect(request.reason).toBe('Проверены данные по попытке')
      expect(request.reauthenticationProof).toBeTruthy()
      expect(request.password).toBeUndefined()
      attempts++
      if (attempts === 1) {
        await route.fulfill({ status: 503, json: {
          code: 'VERIFICATION_REVIEW_UNAVAILABLE', detail: 'Проверка подтверждающих данных Взлёт недоступна.',
        } })
      } else {
        await route.fulfill({ json: {
          commandId, disposition: 'APPLIED', reviewedAt: '2026-11-30T11:00:00Z',
          evidenceSha256: 'a'.repeat(64), changeEventId: '90000000-0000-0000-0000-000000000001',
        } })
      }
    })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: /Состояние интеграций:/ }).click()
    const review = page.getByRole('region', { name: 'Разбор изменений дат поверки' })
    await review.getByRole('button', { name: /Проверить команду поверки, строка 2/ }).press('Enter')
    const disposition = review.getByLabel('Результат проверки')
    await expect(disposition).toBeFocused()
    await disposition.selectOption('APPLIED')
    const reason = review.getByLabel('Обоснование решения')
    await reason.fill('Проверены данные по попытке')
    const passwordField = review.getByLabel('Текущий пароль')
    const submit = review.getByRole('button', { name: 'Проверить и записать решение' })
    await passwordField.fill(password + '-changed')
    await submit.click()
    await expect(review.getByRole('alert')).toContainText('данных Взлёт недоступна')
    await expect(disposition).toHaveValue('APPLIED')
    await expect(reason).toHaveValue('Проверены данные по попытке')
    await expect(passwordField).toHaveValue('')
    await expect(review.getByRole('table')).toContainText(deviceId)

    await passwordField.fill(password + '-changed')
    const reauthentication = page.waitForRequest(req => req.url().endsWith('/session/reauthenticate'))
    await submit.click()
    expect((await reauthentication).postDataJSON().action).toBe(`verification.bulk.review:${commandId}`)
    await expect(review.getByRole('status').filter({ hasText: 'Решение записано' })).toBeVisible()
    await expect(review.getByText('На этой странице нет команд для проверки.')).toBeVisible()
    await expect(reason).toHaveCount(0)
    expect(attempts).toBe(2)
  })

  test('reconciles an uncertain reassignment after a source evidence disagreement', async ({ page }) => {
    const commandId = '60000000-0000-0000-0000-000000000004'
    const deviceId = '50000000-0000-0000-0000-000000000004'
    const reason = 'В источнике подтверждён откат попытки'
    const path = '**/api/v1/administration/reassignment-command-reviews'
    let attempts = 0
    await page.route(path, route => route.fulfill({ json: attempts < 2
      ? [{ commandId, deviceId, outcome: 'LEASE_EXPIRED', reviewRequiredAt: '2026-12-02T10:00:00Z' }] : [] }))
    await page.route(`${path}/${commandId}`, async route => {
      expect(route.request().postDataJSON()).toMatchObject({
        disposition: 'NOT_APPLIED', reason, reauthenticationProof: expect.any(String),
      })
      expect(route.request().postDataJSON()).not.toHaveProperty('password')
      if (++attempts === 1) {
        await route.fulfill({ status: 409, json: { code: 'REASSIGNMENT_REVIEW_EVIDENCE_INCONCLUSIVE',
          detail: 'Данные Взлёт не подтверждают выбранный результат для этой попытки.' } })
        return
      }
      await route.fulfill({ json: { commandId, reviewerId: '90000000-0000-0000-0000-000000000001',
        reason, disposition: 'NOT_APPLIED', reviewedAt: '2026-12-02T10:01:00Z',
        evidenceSha256: 'd'.repeat(64), changeEventId: null } })
    })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: /Состояние интеграций:/ }).click()
    const review = page.getByRole('region', { name: 'Проверка переназначений' })
    await expect(review.getByRole('table')).toContainText(deviceId)
    await review.getByRole('button', { name: 'Проверить', exact: true }).press('Enter')
    const disposition = review.getByLabel('Результат проверки')
    await expect(disposition).toBeFocused()
    await disposition.selectOption('NOT_APPLIED')
    await review.getByLabel('Обоснование решения').fill(reason)
    const passwordField = review.getByLabel('Текущий пароль')
    const submit = review.getByRole('button', { name: 'Проверить и записать решение' })
    await passwordField.fill(password + '-changed')
    await submit.click()
    await expect(review.getByRole('alert')).toContainText('не подтверждают выбранный результат')
    await expect(review.getByLabel('Обоснование решения')).toHaveValue(reason)
    await expect(disposition).toHaveValue('NOT_APPLIED')
    await expect(passwordField).toHaveValue('')

    await passwordField.fill(password + '-changed')
    const authentication = page.waitForRequest(request => request.url().endsWith('/session/reauthenticate'))
    await submit.click()
    expect((await authentication).postDataJSON().action).toBe(`device.reassign.review:${commandId}`)
    await expect(review.getByRole('status').filter({ hasText: 'Изменение не применено' })).toBeVisible()
    await expect(review.getByText('На этой странице нет команд для проверки.')).toBeVisible()
    expect(attempts).toBe(2)
  })

  test('previews a bulk verification upload and downloads row problems', async ({ page }, testInfo) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const devices = await page.request.get('/api/v1/devices?q=MD-77201')
    expect(devices.status()).toBe(200)
    const device = (await devices.json()).items.find((item: { serial: string }) => item.serial === 'MD-77201')
    expect(device).toBeDefined()
    const before = await (await page.request.get('/api/v1/devices/' + device.id)).json()
    const quoted = (value: string) => '"' + value.replaceAll('"', '""') + '"'
    const csv = Buffer.from([
      '\uFEFFname;serial;date',
      [quoted(device.name), quoted(device.serial), '1.5.27'].join(';'),
      ...Array.from({ length: 25 }, (_, index) => `Missing;UNLISTED-${index};1.5.27`),
      'Invalid;UNLISTED-INVALID;31.02.2027',
    ].join('\r\n'))
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    const preview = page.getByRole('region', { name: 'Массовая проверка дат поверки' })
    const file = preview.getByLabel('Файл поверок')
    const submit = preview.getByRole('button', { name: 'Проверить файл' })
    await file.setInputFiles({ name: 'invalid.txt', mimeType: 'text/plain', buffer: Buffer.from('invalid') })
    await expect(preview.getByRole('alert')).toContainText('CSV или XLSX')
    await expect(submit).toBeDisabled()
    await file.setInputFiles({ name: 'verification.csv', mimeType: 'text/plain', buffer: csv })
    await preview.getByLabel('Разделитель CSV').selectOption('semicolon')
    await preview.getByLabel('Первая строка содержит заголовки').check()
    await submit.click()
    await expect(preview.getByRole('status')).toContainText('Проверено строк — 27')
    const table = preview.getByRole('region', { name: 'Строки предварительной проверки' }).getByRole('table')
    await expect(table.getByRole('cell', { name: '01.05.2027' }).first()).toBeVisible()
    await expect(table.getByRole('cell', { name: device.serial, exact: true })).toBeVisible()
    await preview.getByRole('button', { name: 'Следующая', exact: true }).click()
    await expect(table.getByRole('cell', { name: 'Некорректная дата' })).toBeVisible()
    await preview.getByRole('button', { name: 'К изменению', exact: true }).click()
    await expect(table.getByRole('row')).toHaveCount(2)
    const planResponse = page.waitForResponse(response => response.url().endsWith('/execution-plans'))
    await preview.getByRole('button', { name: 'Подготовить план изменений' }).click()
    const prepared = await (await planResponse).json()
    const plan = preview.getByRole('region', { name: 'План изменений' })
    const plannedRow = plan.getByRole('table', { name: 'Даты поверки в плане' }).getByRole('row').nth(1)
    await expect(plannedRow.getByRole('cell').last()).toHaveText('01.05.2027')
    await expect(plannedRow.getByRole('cell').nth(3)).toHaveText(
      (before.nextVerificationDate ?? before.lastVerificationDate)?.split('-').reverse().join('.') ?? '—')
    await expect(plan.getByText('Применение в Взлёт отключено.', { exact: false })).toBeVisible()
    const csrf = decodeURIComponent((await page.context().cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value)
    const blocked = await page.request.post(`/api/v1/bulk-verification-jobs/${prepared.previewId}/confirm`, {
      headers: { 'X-XSRF-TOKEN': csrf, 'Idempotency-Key': 'disabled-verification-confirmation' },
      data: { planId: prepared.id, planSha256: prepared.planSha256, reason: 'Browser fixture' },
    })
    expect(blocked.status()).toBe(503)
    expect((await blocked.json()).code).toBe('VERIFICATION_WRITE_DISABLED')
    const pendingReviews = await page.request.get('/api/v1/administration/verification-command-reviews')
    expect(pendingReviews.status()).toBe(200)
    expect(await pendingReviews.json()).toEqual([])
    await preview.getByText('Контрольные суммы', { exact: true }).click()
    const uploadHash = createHash('sha256').update(csv).digest('hex')
    await expect(preview.getByText(uploadHash, { exact: true })).toBeVisible()
    await preview.getByRole('button', { name: 'Проблемы', exact: true }).click()
    const downloaded = page.waitForEvent('download')
    await preview.getByRole('button', { name: 'Скачать проблемы' }).click()
    const download = await downloaded
    expect(download.suggestedFilename()).toBe('verification-preview-issues.json')
    const chunks: Buffer[] = []
    for await (const chunk of await download.createReadStream()) chunks.push(chunk)
    const diagnostics = JSON.parse(Buffer.concat(chunks).toString('utf-8'))
    expect(diagnostics.sourceSha256).toBe(uploadHash)
    expect(diagnostics.rows).toHaveLength(26)
    expect(diagnostics.rows.every((row: { state: string }) => row.state !== 'VALID')).toBe(true)
    expect(await (await page.request.get('/api/v1/devices/' + device.id)).json()).toEqual(before)
    await preview.getByRole('button', { name: 'К изменению', exact: true }).click()
    await preview.screenshot({ path: testInfo.outputPath('bulk-verification-preview.png') })
    const sourceDownload = page.waitForEvent('download')
    await preview.getByRole('button', { name: 'Скачать исходный файл' }).click()
    const sourceChunks: Buffer[] = []
    for await (const chunk of await (await sourceDownload).createReadStream()) sourceChunks.push(chunk)
    expect(Buffer.concat(sourceChunks)).toEqual(csv)

    await page.getByRole('button', { name: 'Обзор', exact: true }).click()
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    const saved = preview.getByLabel('Мои сохранённые проверки')
    await expect(saved.locator('option')).toHaveCount(2)
    await saved.selectOption({ index: 1 })
    await preview.getByRole('button', { name: 'Открыть проверку' }).click()
    await expect(preview.getByRole('status')).toContainText('Проверено строк — 27')
    await expect(table.getByRole('cell', { name: device.serial, exact: true })).toBeVisible()
    await preview.getByLabel('Первая строка содержит заголовки').check()
    await expect(table).toHaveCount(0)
  })

  test('retries the same verification confirmation and reopens its command results', async ({ page }) => {
    const receiptId = '74000000-0000-0000-0000-000000000001'
    const commandId = '74000000-0000-0000-0000-000000000002'
    const eventId = '74000000-0000-0000-0000-000000000003'
    let receipt: { id: string; planId: string; previewId: string; confirmedAt: string; reauthenticatedAt: string } | undefined
    let applied = false
    const keys: string[] = []
    await page.route('**/execution-plans/*/confirmation-availability', route => route.fulfill({ json: { available: true } }))
    await page.route('**/bulk-verification-jobs/*/confirmations', route => route.fulfill({ json: receipt ? [receipt] : [] }))
    await page.route('**/bulk-verification-jobs/*/confirm', async route => {
      const request = route.request()
      const body = request.postDataJSON()
      expect(body.planSha256).toMatch(/^[0-9a-f]{64}$/)
      expect(body.reason).toBe('Даты сверены с документами')
      expect(body.reauthenticationProof).toBeTruthy()
      expect(body.password).toBeUndefined()
      keys.push(request.headers()['idempotency-key'])
      if (keys.length === 1) {
        await route.abort('failed')
      } else {
        receipt = { id: receiptId, planId: body.planId, previewId: new URL(request.url()).pathname.split('/').at(-2)!,
          confirmedAt: '2026-12-01T07:30:00Z', reauthenticatedAt: '2026-12-01T07:29:59Z' }
        await route.fulfill({ status: 201, json: receipt })
      }
    })

    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const devices = await page.request.get('/api/v1/devices?q=MD-77201')
    const device = (await devices.json()).items.find((item: { serial: string }) => item.serial === 'MD-77201')
    expect(device).toBeDefined()
    await page.route(`**/confirmations/${receiptId}/commands`, route => route.fulfill({ json: [{
      id: commandId, row: 1, deviceId: device.id, state: applied ? 'SUCCEEDED' : 'PENDING',
      outcome: applied ? 'APPLIED' : null, changeEventId: applied ? eventId : null,
      queuedAt: '2026-12-01T07:30:00Z', startedAt: null, finishedAt: null,
    }] }))

    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    const workspace = page.getByRole('region', { name: 'Массовая проверка дат поверки' })
    const source = [device.name, device.serial, '02.05.2027']
      .map(value => '"' + value.replaceAll('"', '""') + '"').join(',')
    await workspace.getByLabel('Файл поверок').setInputFiles({
      name: 'confirm-verification.csv', mimeType: 'text/csv', buffer: Buffer.from(source),
    })
    await workspace.getByRole('button', { name: 'Проверить файл' }).click()
    await workspace.getByRole('button', { name: 'Подготовить план изменений' }).click()
    const reason = workspace.getByLabel('Причина изменения')
    await reason.fill('Даты сверены с документами')
    const currentPassword = workspace.getByLabel('Текущий пароль')
    await currentPassword.fill(password + '-changed')
    await workspace.getByRole('button', { name: 'Подтвердить изменения' }).click()
    await expect(workspace.getByRole('alert')).toContainText('Повторите тот же запрос')
    await expect(currentPassword).toHaveValue('')
    await expect(reason).toHaveValue('Даты сверены с документами')

    const reauthentication = page.waitForRequest(req => req.url().endsWith('/session/reauthenticate'))
    await currentPassword.fill(password + '-changed')
    await workspace.getByRole('button', { name: 'Повторить подтверждение' }).click()
    const proofAction = (await reauthentication).postDataJSON().action
    const results = workspace.getByRole('table', { name: 'Результаты изменений дат поверки' })
    await expect(results).toContainText('В ожидании')
    expect(keys[0]).toBeTruthy()
    expect(keys).toEqual([keys[0], keys[0]])
    expect(proofAction).toBe('verification.bulk.confirm:' + receipt!.planId)

    applied = true
    await workspace.getByRole('button', { name: 'Обновить результаты' }).click()
    await expect(results).toContainText(eventId)
    const download = page.waitForEvent('download')
    await workspace.getByRole('button', { name: 'Скачать результаты изменений' }).click()
    const exported = await download
    expect(exported.suggestedFilename()).toBe(`verification-results-${receiptId}.json`)
    const chunks: Buffer[] = []
    for await (const chunk of await exported.createReadStream()) chunks.push(chunk)
    expect(JSON.parse(Buffer.concat(chunks).toString('utf8'))).toMatchObject({
      receipt: { id: receiptId }, commands: [{ id: commandId, state: 'SUCCEEDED', changeEventId: eventId }],
    })

    await page.getByRole('button', { name: 'Обзор', exact: true }).click()
    await page.getByRole('button', { name: 'Отчёты', exact: true }).click()
    await workspace.getByLabel('Мои сохранённые проверки').selectOption(receipt!.previewId)
    await workspace.getByRole('button', { name: 'Открыть проверку' }).click()
    await expect(results).toContainText(eventId)
  })

  test('connects scoped job events and closes workspace access after another tab logs out', async ({ page, context }) => {
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Фоновые задания', exact: true }).click()
    const tray = page.getByRole('region', { name: 'Фоновые задания', exact: true })
    await expect(tray.getByText(/События подключены/)).toBeVisible()
    await expect(tray.getByText('Активных заданий: 0', { exact: true })).toBeVisible()
    await tray.getByRole('combobox', { name: 'Чьи задания', exact: true }).selectOption('all')
    await expect(tray.getByText(/События подключены/)).toBeVisible()
    const csrf = (await context.cookies()).find(c => c.name === 'XSRF-TOKEN')!.value
    expect((await page.request.post('/api/v1/session/logout', { headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf) } })).status()).toBe(204)
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible({ timeout: 8000 })
    expect((await page.request.get('/api/v1/events')).status()).toBe(401)
  })

  test('manages staff accounts, enforces rotation, revokes access and shows the account audit', async ({ page, browser }, testInfo) => {
    await page.setViewportSize({ width: 1280, height: 900 })
    await login(page, password + '-changed')
    await page.getByRole('button', { name: 'Администрирование', exact: true }).click()
    const accounts = page.getByRole('region', { name: 'Пользователи и роли', exact: true })
    const staffName = 'browser.staff'
    const temporary = 'Synthetic-staff-temporary-2026'
    const changed = 'Synthetic-staff-changed-2026'
    const reset = 'Synthetic-staff-reset-2026'
    async function confirm(action: string) {
      const form = accounts.getByRole('region', { name: action, exact: true })
      await form.getByLabel('Причина изменения', { exact: true }).fill('Проверка управления сотрудниками')
      await form.getByLabel('Ваш пароль администратора', { exact: true }).fill(password + '-changed')
      await form.getByLabel('Подтверждаю действие и выбранные права', { exact: true }).check()
      await form.getByRole('button', { name: 'Подтвердить действие', exact: true }).click()
      await expect(form).not.toBeVisible()
    }
    await accounts.getByRole('button', { name: 'Создать учётную запись', exact: true }).click()
    const create = accounts.getByRole('region', { name: 'Создать учётную запись', exact: true })
    await create.getByLabel('Новый логин', { exact: true }).fill(staffName)
    await create.getByLabel('Имя сотрудника', { exact: true }).fill('Browser Staff')
    await create.getByLabel('Временный пароль', { exact: true }).fill(temporary)
    await page.screenshot({ path: testInfo.outputPath('account-create-form.png'), fullPage: true })
    await confirm('Создать учётную запись')
    await accounts.getByLabel('Логин или имя', { exact: true }).fill(staffName)
    await accounts.getByRole('button', { name: 'Найти пользователя', exact: true }).click()
    const row = accounts.getByRole('row').filter({ hasText: staffName })
    await expect(row).toContainText('Требуется смена пароля')
    const list = await page.request.get('/api/v1/administration/users?q=' + staffName)
    const user = (await list.json()).items[0]
    const staffContext = await browser.newContext({ baseURL: new URL(page.url()).origin })
    try {
      const staffPage = await staffContext.newPage()
      async function staffLogin(value: string) {
        await staffPage.goto('/')
        await staffPage.getByLabel('Логин', { exact: true }).fill(staffName)
        await staffPage.getByLabel('Пароль', { exact: true }).fill(value)
        await staffPage.getByRole('button', { name: 'Войти', exact: true }).click()
      }
      await staffLogin(temporary)
      await expect(staffPage.getByRole('heading', { name: 'Смените временный пароль' })).toBeVisible()
      expect((await staffPage.request.get('/api/v1/devices')).status()).toBe(403)
      await staffPage.getByLabel('Текущий пароль', { exact: true }).fill(temporary)
      await staffPage.getByLabel('Новый пароль', { exact: true }).fill(changed)
      await staffPage.getByLabel('Повторите новый пароль', { exact: true }).fill(changed)
      await staffPage.getByRole('button', { name: 'Сохранить и продолжить' }).click()
      await expect(staffPage.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
      await expect(staffPage.getByRole('button', { name: 'Администрирование', exact: true })).toHaveCount(0)
      await staffPage.getByRole('button', { name: 'Отчёты', exact: true }).click()
      await expect(staffPage.getByRole('heading', { name: 'Отчёты', exact: true })).toBeVisible()
      await expect(staffPage.getByLabel('Файл поверок')).toHaveCount(0)
      await expect(staffPage.getByRole('region', { name: 'Профили отчётов' })).toHaveCount(0)
      await expect(staffPage.getByRole('region', { name: 'Сравнительные отчёты TGK01' })).toHaveCount(0)
      expect((await staffPage.request.get('/api/v1/report-profiles')).status()).toBe(403)
      await expect(staffPage.getByRole('region', { name: 'Предпросмотр расписания TGK01' })).toHaveCount(0)
      expect((await staffPage.request.get('/api/v1/report-schedules')).status()).toBe(403)
      const staffCsrf = (await staffContext.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value
      const deniedSchedule = await staffPage.request.post('/api/v1/report-schedules/preview-periods', {
        headers: { 'X-XSRF-TOKEN': decodeURIComponent(staffCsrf) },
        data: { dayOfMonth: 1, runTime: '09:00', timeZone: 'Europe/Moscow' },
      })
      expect(deniedSchedule.status()).toBe(403)
      expect((await deniedSchedule.json()).code).toBe('ACCESS_DENIED')
      expect((await staffPage.request.get('/api/v1/administration/users')).status()).toBe(403)
      expect((await staffPage.request.get('/api/v1/administration/users/' + user.id + '/audit')).status()).toBe(403)
      await accounts.getByRole('button', { name: 'Обновить пользователей', exact: true }).click()
      await expect(row).toBeVisible()
      await row.getByRole('button', { name: 'Профиль и права', exact: true }).click()
      const update = accounts.getByRole('region', { name: 'Изменить профиль и права', exact: true })
      await update.getByLabel('Наблюдатель', { exact: true }).uncheck()
      await update.getByLabel('Оператор', { exact: true }).check()
      await confirm('Изменить профиль и права')
      expect((await staffPage.request.get('/api/v1/devices')).status()).toBe(401)
      await staffLogin(changed)
      await expect(staffPage.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
      await row.getByRole('button', { name: 'Отозвать сессии', exact: true }).click()
      await confirm('Отозвать все сессии')
      expect((await staffPage.request.get('/api/v1/devices')).status()).toBe(401)
      await row.getByRole('button', { name: 'Сбросить пароль', exact: true }).click()
      await accounts.getByRole('region', { name: 'Сбросить пароль', exact: true }).getByLabel('Временный пароль', { exact: true }).fill(reset)
      await confirm('Сбросить пароль')
      await staffLogin(reset)
      await expect(staffPage.getByRole('heading', { name: 'Смените временный пароль' })).toBeVisible()
      await row.getByRole('button', { name: 'Профиль и права', exact: true }).click()
      await accounts.getByRole('region', { name: 'Изменить профиль и права', exact: true }).getByLabel('Учётная запись включена', { exact: true }).uncheck()
      await confirm('Изменить профиль и права')
      await expect(row).toContainText('Отключена')
      expect((await staffPage.request.get('/api/v1/devices')).status()).toBe(401)
      await row.getByRole('button', { name: 'Журнал аккаунта', exact: true }).click()
      const audit = accounts.getByRole('region', { name: 'Журнал учётной записи', exact: true })
      await expect(audit.locator('details')).toHaveCount(5)
      await audit.locator('details').last().locator('summary').click()
      await expect(audit).toContainText('Проверка управления сотрудниками')
      const record = await page.request.get('/api/v1/administration/users/' + user.id + '/audit')
      const body = await record.text()
      expect(body).not.toContain(temporary)
      expect(body).not.toContain(reset)
      expect(body).not.toContain('passwordHash')
      await page.evaluate(() => window.scrollTo(0, 0))
      await page.screenshot({ path: testInfo.outputPath('account-management.png'), fullPage: true })
    } finally { await staffContext.close() }
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/administration/users')).status()).toBe(401)
  })

  test('edits an operational profile and resolves a real concurrent change without losing either draft', async ({ page, context }, testInfo) => {
    await page.setViewportSize({ width: 1440, height: 1000 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const csrf = decodeURIComponent((await context.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value)
    const eligible = await page.request.get('/api/v1/uutes?reviewState=REVIEWED&limit=1')
    expect(eligible.status()).toBe(200)
    const uute = (await eligible.json()).items[0]
    expect(uute).toBeTruthy()
    await page.getByRole('button', { name: 'Адреса и УУТЭ', exact: true }).click()
    await page.getByRole('combobox', { name: 'Сопоставление', exact: true }).selectOption('REVIEWED')
    await page.locator(`tr[data-record-id="${uute.id}"]`).click()
    const inspector = page.getByRole('dialog', { name: 'Карточка УУТЭ', exact: true })
    const profile = inspector.getByRole('region', { name: 'Операционный профиль', exact: true })
    await profile.getByRole('button', { name: 'Изменить профиль', exact: true }).click()
    await profile.getByRole('textbox', { name: 'Домофон и доступ', exact: true }).fill('Browser operational baseline')
    await profile.getByRole('combobox', { name: 'Состояние УУТЭ', exact: true }).selectOption('FAULTY')
    await profile.getByRole('textbox', { name: 'Причина изменения', exact: true }).fill('Browser verified initial profile')
    const saved = page.waitForResponse(response => response.url().includes('/operational-profile') && response.request().method() === 'PATCH')
    await profile.getByRole('button', { name: 'Сохранить профиль', exact: true }).click()
    expect((await saved).status()).toBe(200)
    await profile.getByRole('button', { name: 'Изменить профиль', exact: true }).click()
    await profile.getByRole('textbox', { name: 'Домофон и доступ', exact: true }).fill('Browser retained draft')
    await profile.getByRole('textbox', { name: 'Причина изменения', exact: true }).fill('Browser explicit conflict resolution')
    const current = await (await page.request.get(`/api/v1/uutes/${uute.id}/operational-profile`)).json()
    const other = await page.request.patch(`/api/v1/uutes/${uute.id}/operational-profile`, {
      headers: { 'X-XSRF-TOKEN': csrf, 'Idempotency-Key': `browser-concurrent-${crypto.randomUUID()}` },
      data: { expectedVersion: current.version, changes: { accessNotes: 'Concurrent editor value', heatSupplySource: 'Concurrent source retained' }, reason: 'Synthetic concurrent editor' },
    })
    expect(other.status()).toBe(200)
    await profile.getByRole('button', { name: 'Сохранить профиль', exact: true }).click()
    await expect(profile.getByRole('heading', { name: 'Профиль изменился после открытия' })).toBeVisible()
    await expect(profile.getByRole('textbox', { name: 'Домофон и доступ', exact: true })).toHaveValue('Browser retained draft')
    await page.screenshot({ path: testInfo.outputPath('operational-conflict.png'), fullPage: true })
    await profile.getByRole('combobox', { name: 'Выбор: Домофон и доступ', exact: true }).selectOption('mine')
    await profile.getByRole('button', { name: 'Обновить черновик выбранными значениями', exact: true }).click()
    await expect(profile.getByRole('textbox', { name: 'Источник теплоснабжения', exact: true })).toHaveValue('Concurrent source retained')
    const resolved = page.waitForResponse(response => response.url().includes('/operational-profile') && response.request().method() === 'PATCH')
    await profile.getByRole('button', { name: 'Сохранить профиль', exact: true }).click()
    expect((await resolved).status()).toBe(200)
    const final = await (await page.request.get(`/api/v1/uutes/${uute.id}/operational-profile`)).json()
    expect(final.fields.accessNotes).toBe('Browser retained draft')
    expect(final.fields.heatSupplySource).toBe('Concurrent source retained')
    expect(final.version).toBe(current.version + 2)
    const operations = inspector.getByRole('region', { name: 'История операций УУТЭ', exact: true })
    await expect(operations.getByRole('heading', { name: 'Операционный профиль УУТЭ изменён' })).toHaveCount(3)
    await inspector.getByRole('button', { name: 'Закрыть', exact: true }).click()
    const uuteRow = page.locator(`tr[data-record-id="${uute.id}"]`)
    await expect(uuteRow.locator('td[data-column="operationalState"]')).toHaveText('Не исправен')
    await page.getByText('Дополнительные фильтры', { exact: true }).click()
    await page.getByRole('combobox', { name: 'Состояние УУТЭ', exact: true }).selectOption('FAULTY')
    await page.getByRole('button', { name: 'Применить фильтры', exact: true }).click()
    await expect(page.getByRole('table', { name: 'Реестр УУТЭ' }).locator('tbody tr[data-record-id]')).toHaveCount(1)
    await expect(uuteRow).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath('uute-operations.png'), fullPage: true })
    const originalViewport = page.viewportSize()
    await page.setViewportSize({ width: 375, height: 780 })
    await expect(page.locator('.mobile-registry')).toContainText('Не исправен')
    await page.screenshot({ path: testInfo.outputPath('uute-operations-mobile.png'), fullPage: true })
    const bodyOverflow = await page.evaluate(() => document.body.scrollWidth - document.body.clientWidth)
    expect(bodyOverflow).toBeLessThanOrEqual(0)
    if (originalViewport) await page.setViewportSize(originalViewport)
    await page.getByRole('button', { name: 'История', exact: true }).click()
    await page.getByText('Дополнительные фильтры', { exact: true }).click()
    await page.getByRole('combobox', { name: 'Событие', exact: true }).selectOption('UUTE_OPERATIONAL_PROFILE_CHANGED')
    await page.getByRole('button', { name: 'Применить', exact: true }).click()
    const event = page.locator('.history-event').filter({ has: page.getByRole('heading', { name: 'Операционный профиль УУТЭ изменён' }) }).first()
    await event.getByText('Подробнее', { exact: true }).click()
    await expect(event.getByRole('cell', { name: 'Browser retained draft', exact: true })).toBeVisible()
  })


  test('runs the issue workflow with real commands, conflicts, work logs and board confirmation', async ({ page, context }, testInfo) => {
    test.setTimeout(75000)
    await page.setViewportSize({ width: 1440, height: 1000 })
    await login(page, password + '-changed')
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const csrf = decodeURIComponent((await context.cookies()).find(cookie => cookie.name === 'XSRF-TOKEN')!.value)
    const eligible = await page.request.get('/api/v1/uutes?reviewState=REVIEWED&limit=1')
    const uute = (await eligible.json()).items[0]
    expect(uute).toBeTruthy()
    const uuteDetail=await (await page.request.get('/api/v1/uutes/'+uute.id)).json()
    const linkedDevice=uuteDetail.devices[0]
    expect(linkedDevice).toBeTruthy()
    await page.getByRole('button', { name: 'Неисправности', exact: true }).click()
    await page.getByRole('button', { name: 'Создать неисправность', exact: true }).click()
    const create = page.getByRole('form', { name: 'Создание неисправности', exact: true })
    await create.getByRole('combobox', { name: 'УУТЭ *', exact: true }).selectOption(uute.id)
    await create.getByRole('combobox', { name: 'Прибор', exact: true }).selectOption(linkedDevice.id)
    await create.getByRole('textbox', { name: 'Описание неисправности *', exact: true }).fill('Browser synthetic issue: replace the seal')
    await create.getByRole('combobox', { name: 'Приоритет *', exact: true }).selectOption('HIGH')
    await create.getByRole('textbox', { name: 'Требуемые работы', exact: true }).fill('Inspect and replace the synthetic seal')
    await create.getByRole('textbox', { name: 'Оборудование или материал', exact: true }).fill('Synthetic seal')
    await create.getByRole('textbox', { name: 'Количество', exact: true }).fill('2,5')
    await create.getByLabel('Срок выполнения', { exact: true }).fill('2030-01-20')
    await expect(create.getByRole('option', { name: /Verification Admin \(verification_admin\)/ })).toHaveCount(1)
    const assignee = await create.getByRole('option', { name: /Verification Admin \(verification_admin\)/ }).getAttribute('value')
    await create.getByRole('combobox', { name: 'Ответственный', exact: true }).selectOption(assignee!)
    await create.getByRole('textbox', { name: 'Причина создания *', exact: true }).fill('Synthetic browser workflow')
    await page.screenshot({ path: testInfo.outputPath('issue-create.png'), fullPage: true })
    await create.getByRole('button', { name: 'Сохранить неисправность', exact: true }).click()
    const detail = page.getByRole('dialog', { name: 'Карточка неисправности', exact: true })
    await expect(detail.getByRole('heading', { name: /^INC-/ })).toBeVisible()
    const number = (await detail.getByRole('heading', { name: /^INC-/ }).textContent())!
    const list = await page.request.get('/api/v1/issues?q=' + encodeURIComponent(number))
    const issueId = (await list.json()).items[0].id
    async function current() { const response = await page.request.get('/api/v1/issues/' + issueId); expect(response.status()).toBe(200); return response.json() }
    expect((await current()).fields.equipmentQuantity).toBe(2.5)
    expect((await current()).assigneeName).toBe('Verification Admin')
    await detail.getByRole('button', { name: 'Добавить запись', exact: true }).click()
    const comment = detail.getByRole('form', { name: 'Новая запись журнала', exact: true })
    await comment.getByRole('textbox', { name: 'Текст записи *', exact: true }).fill('Synthetic inspection completed')
    await comment.getByLabel('Запись о выполненной работе', { exact: true }).check()
    await comment.getByRole('button', { name: 'Добавить запись в журнал', exact: true }).click()
    await expect(detail.getByRole('region', { name: 'Журнал работ и комментарии', exact: true })).toContainText('Synthetic inspection completed')
    async function transition(state: string, reason: string) {
      await detail.getByRole('button', { name: 'Изменить состояние', exact: true }).click()
      const form = detail.getByRole('form', { name: 'Изменение состояния неисправности', exact: true })
      await form.getByRole('combobox', { name: 'Новое состояние *', exact: true }).selectOption(state)
      await form.getByRole('textbox', { name: 'Причина перехода *', exact: true }).fill(reason)
      if (state === 'RESOLVED') {
        await form.getByRole('textbox', { name: 'Результат устранения *', exact: true }).fill('Synthetic seal replaced')
        await form.getByRole('textbox', { name: 'Проверка результата', exact: true }).fill('Synthetic reading checked')
      }
      await form.getByRole('button', { name: 'Подтвердить переход', exact: true }).click()
      await expect(form).not.toBeVisible()
      await expect(detail.getByRole('button', { name: 'Обновить карточку', exact: true })).toBeVisible()
      expect((await current()).state).toBe(state)
    }
    await transition('IN_PROGRESS', 'Work started')
    await transition('BLOCKED', 'Waiting for synthetic materials')
    await transition('IN_PROGRESS', 'Synthetic materials received')
    await transition('RESOLVED', 'Work and verification completed')
    await transition('IN_PROGRESS', 'Recheck required')
    expect((await current()).resolvedAt).toBeNull()
    expect((await current()).fields).not.toHaveProperty('resolutionSummary')
    await expect(detail.getByRole('region', { name: 'История состояний', exact: true })).toContainText('Synthetic reading checked')
    await detail.getByRole('button', { name: 'Редактировать неисправность', exact: true }).click()
    const editor = detail.getByRole('form', { name: 'Изменение неисправности', exact: true })
    await editor.getByRole('textbox', { name: 'Описание неисправности *', exact: true }).fill('Browser draft must survive')
    await editor.getByRole('textbox', { name: 'Причина изменения *', exact: true }).fill('Concurrent synthetic verification')
    page.once('dialog', dialog => dialog.dismiss())
    await detail.getByRole('button', { name: 'Закрыть карточку', exact: true }).click()
    await expect(editor).toBeVisible()
    const snapshot = await current()
    const concurrent = await page.request.patch('/api/v1/issues/' + issueId, { headers: { 'X-XSRF-TOKEN': csrf, 'Idempotency-Key': 'browser-issue-conflict-' + issueId }, data: { expectedVersion: snapshot.version, changeAssignee: false, changes: { description: 'Synthetic colleague draft', materialRequirement: 'Retain colleague material request' }, reason: 'Synthetic competing edit' } })
    expect(concurrent.status()).toBe(200)
    await editor.getByRole('button', { name: 'Сохранить неисправность', exact: true }).click()
    await expect(editor.getByRole('heading', { name: 'Запись изменилась после открытия', exact: true })).toBeVisible()
    await expect(editor.getByRole('textbox', { name: 'Описание неисправности *', exact: true })).toHaveValue('Browser draft must survive')
    await editor.getByLabel('Мой черновик: Browser draft must survive', { exact: true }).check()
    await editor.getByRole('button', { name: 'Обновить черновик для повторного сохранения', exact: true }).click()
    await expect(editor.getByRole('textbox', { name: 'Потребность в материалах', exact: true })).toHaveValue('Retain colleague material request')
    await editor.getByRole('button', { name: 'Сохранить неисправность', exact: true }).click()
    await expect(editor).not.toBeVisible()
    expect((await current()).fields.description).toBe('Browser draft must survive')
    expect((await current()).fields.materialRequirement).toBe('Retain colleague material request')
    await page.setViewportSize({ width: 390, height: 844 })
    await page.screenshot({ path: testInfo.outputPath('issue-detail-mobile.png'), fullPage: true })
    await detail.getByRole('button', { name: 'Закрыть карточку', exact: true }).click()
    await page.setViewportSize({ width: 1440, height: 1000 })
    await page.getByRole('button', { name: 'Доска', exact: true }).click()
    const card = page.getByRole('button', { name: new RegExp(number + ' ·') })
    const blocked = page.getByRole('region', { name: 'Колонка: Заблокирована', exact: true })
    await card.dragTo(blocked)
    const boardTransition = detail.getByRole('form', { name: 'Изменение состояния неисправности', exact: true })
    await expect(boardTransition.getByRole('combobox', { name: 'Новое состояние *', exact: true })).toHaveValue('BLOCKED')
    expect((await current()).state).toBe('IN_PROGRESS')
    await boardTransition.getByRole('textbox', { name: 'Причина перехода *', exact: true }).fill('Board transition explicitly confirmed')
    await boardTransition.getByRole('button', { name: 'Подтвердить переход', exact: true }).click()
    await expect(boardTransition).not.toBeVisible()
    expect((await current()).state).toBe('BLOCKED')
    const transitions = await page.request.get('/api/v1/issues/' + issueId + '/transitions')
    expect((await transitions.json()).totalEstimate).toBe(6)
    const comments = await page.request.get('/api/v1/issues/' + issueId + '/comments')
    expect((await comments.json()).items[0].comment.workLog).toBe(true)
    await detail.getByRole('button', { name: 'Закрыть карточку', exact: true }).click()
    await expect(blocked).toContainText('Browser draft must survive')
    await page.screenshot({ path: testInfo.outputPath('issue-board.png'), fullPage: true })
    for (const query of [number, issueId]) {
      await page.getByRole('textbox', { name: 'Глобальный поиск', exact: true }).fill(query)
      const search=page.getByRole('region', { name: 'Результаты глобального поиска', exact: true })
      const matches=search.getByRole('region', { name: 'Неисправности', exact: true })
      await expect(matches).toContainText('Изменено:')
      await matches.getByRole('button', { name: new RegExp(number+' · Browser draft must survive') }).click()
      await expect(detail.getByRole('heading', { name: number, exact: true })).toBeVisible()
      await detail.getByRole('button', { name: 'Закрыть карточку', exact: true }).click()
    }

    const targets=(await (await page.request.get('/api/v1/uutes?reviewState=REVIEWED&limit=100')).json()).items
    const other=targets.find((item: {id:string}) => item.id!==uute.id)
    expect(other).toBeTruthy()
    for (const [target,description] of [[uute.id,'General UUTE synthetic issue'],[other.id,'Other UUTE synthetic issue']]) {
      const response=await page.request.post('/api/v1/issues',{headers:{'X-XSRF-TOKEN':csrf,'Idempotency-Key':'browser-rollup-'+target},data:{uuteId:target,deviceId:null,fields:{description,priority:'NORMAL'},reason:'Synthetic scoped rollup check'}})
      expect(response.status()).toBe(200)
    }
    const summary=await (await page.request.get('/api/v1/issues/rollups?entityType=UUTE&ids='+uute.id)).json()
    expect(summary.items[0]).toMatchObject({totalCount:2,openCount:2,resolvedCount:0})
    const deviceSummary=await (await page.request.get('/api/v1/issues/rollups?entityType=DEVICE&ids='+linkedDevice.id)).json()
    expect(deviceSummary.items[0]).toMatchObject({totalCount:1,openCount:1})
    await page.getByRole('button',{name:'Адреса и УУТЭ',exact:true}).click()
    const row=page.locator(`tr[data-record-id="${uute.id}"]`)
    const issueLink=row.getByRole('button',{name:'Открыть неисправности: Открыто: 2 · всего: 2',exact:true})
    await expect(issueLink).toBeVisible()
    await issueLink.focus();await page.keyboard.press('Enter')
    await expect(page.getByRole('heading',{name:'Неисправности',exact:true})).toBeVisible()
    await expect(page.getByText('Найдено: 2',{exact:true})).toBeVisible()
    await expect(page.getByText(/Показаны неисправности выбранного УУТЭ/)).toBeVisible()
    await expect(page.getByRole('button',{name:number,exact:true})).toBeVisible()
    await expect(page.getByText('Other UUTE synthetic issue',{exact:true})).toHaveCount(0)
    await page.getByRole('button',{name:'Сбросить фильтры',exact:true}).click()
    await expect(page.getByText('Найдено: 3',{exact:true})).toBeVisible()
    await page.getByRole('textbox',{name:'Глобальный поиск',exact:true}).fill(linkedDevice.id)
    const devices=page.getByRole('region',{name:'Результаты глобального поиска',exact:true}).getByRole('region',{name:'Приборы',exact:true})
    await devices.getByRole('button').first().click()
    const deviceCard=page.getByRole('dialog',{name:'Карточка прибора',exact:true})
    const deviceIssues=deviceCard.getByRole('region',{name:'Связанные неисправности',exact:true})
    await expect(deviceIssues).toContainText('Открыто: 1 · всего: 1')
    await deviceIssues.getByRole('button',{name:'Все связанные неисправности →',exact:true}).click()
    await expect(page.getByText('Найдено: 1',{exact:true})).toBeVisible()
    await expect(page.getByText(/Показаны неисправности выбранного прибора/)).toBeVisible()
    await page.getByRole('button',{name:number,exact:true}).click()
    await transition('IN_PROGRESS','Scoped work restarted')
    await transition('RESOLVED','Scoped repair verified')
    await detail.locator('.issue-relations').getByRole('button').first().click()
    const uuteCard=page.getByRole('dialog',{name:'Карточка УУТЭ',exact:true})
    const related=uuteCard.getByRole('region',{name:'Связанные неисправности',exact:true})
    await expect(related).toContainText('Открыто: 1 · всего: 2')
    await expect(related).toContainText('Устранено: 1 · отменено: 0')
    await expect(related.getByRole('heading',{name:new RegExp('Последняя устранённая неисправность · '+number)})).toBeVisible()
    await expect(related).toContainText('Synthetic reading checked')
    await related.getByRole('heading',{name:/Последняя устранённая неисправность/}).scrollIntoViewIfNeeded()
    await page.screenshot({path:testInfo.outputPath('uute-related-issues.png')})
    await related.getByRole('button',{name:'Все связанные неисправности →',exact:true}).click()
    await expect(page.getByText('Найдено: 2',{exact:true})).toBeVisible()
    await page.getByRole('button',{name:number,exact:true}).click()
    await transition('IN_PROGRESS','Reopen after scoped summary check')
    const reopened=await (await page.request.get('/api/v1/issues/rollups?entityType=UUTE&ids='+uute.id)).json()
    expect(reopened.items[0]).toMatchObject({openCount:2,resolvedCount:0,lastResolved:null})
    await detail.locator('.issue-relations').getByRole('button').first().click()
    const profileRegion=uuteCard.getByRole('region',{name:'Операционный профиль',exact:true})
    await profileRegion.getByRole('button',{name:'Изменить профиль',exact:true}).click()
    await profileRegion.getByRole('textbox',{name:'Домофон и доступ',exact:true}).fill('Draft profile note')
    const deviceOpener=uuteCard.getByRole('button',{name:'Открыть карточку прибора: '+linkedDevice.name,exact:true})
    await deviceOpener.click()
    const deviceDialog=page.getByRole('dialog',{name:'Карточка прибора',exact:true})
    await expect(deviceDialog).toBeVisible()
    await deviceDialog.getByRole('button',{name:/^Показания ·/}).click()
    const readingsDialog=page.getByRole('dialog',{name:'Показания прибора',exact:true})
    await expect(readingsDialog).toBeVisible()
    await readingsDialog.getByRole('button',{name:'← К карточке прибора',exact:true}).click()
    await expect(deviceDialog).toBeVisible()
    await expect(deviceDialog.getByRole('button',{name:/^Показания ·/})).toBeFocused()
    await deviceDialog.getByRole('button',{name:'Создать неисправность',exact:true}).click()
    const newIssueDialog=page.getByRole('dialog',{name:'Новая неисправность',exact:true})
    await expect(newIssueDialog).toBeVisible()
    const uuteSelect=newIssueDialog.getByLabel('УУТЭ *',{exact:true})
    await expect(uuteSelect).toBeDisabled()
    await expect(uuteSelect).toHaveValue(uute.id)
    const deviceSelect=newIssueDialog.getByLabel('Прибор',{exact:true})
    await expect(deviceSelect).toHaveValue(linkedDevice.id)
    await page.keyboard.press('Escape')
    await expect(deviceDialog).toBeVisible()
    await expect(newIssueDialog).toBeHidden()
    await deviceDialog.getByRole('button',{name:'Создать неисправность',exact:true}).click()
    await expect(newIssueDialog).toBeVisible()
    await newIssueDialog.getByLabel('Описание неисправности *',{exact:true}).fill('Synthetic regression issue')
    await newIssueDialog.getByLabel('Причина создания *',{exact:true}).fill('Synthetic linked issue from a device')
    const [issueResponse]=await Promise.all([
      page.waitForResponse(r=>r.url().endsWith('/api/v1/issues')&&r.request().method()==='POST'),
      newIssueDialog.getByRole('button',{name:'Сохранить неисправность',exact:true}).click(),
    ])
    const createdIssue=await issueResponse.json()
    expect(createdIssue).toMatchObject({uuteId:uute.id,deviceId:linkedDevice.id})
    expect(createdIssue.number).toEqual(expect.any(Number))
    await expect(deviceDialog.getByText('Создана неисправность INC-'+createdIssue.number,{exact:true})).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(deviceDialog).toBeHidden()
    await expect(profileRegion.getByRole('textbox',{name:'Домофон и доступ',exact:true})).toHaveValue('Draft profile note')
    await expect(related).toContainText('Открыто: 3 · всего: 3')
    await expect(deviceOpener).toBeFocused()

  })
})

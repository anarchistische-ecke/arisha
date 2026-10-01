import { test, expect, type Page } from '@playwright/test'

const username = process.env.E2E_USERNAME!
const password = process.env.E2E_PASSWORD!

async function login(page: Page, value = password) {
  await page.goto('/')
  await page.getByLabel('Логин', { exact: true }).fill(username)
  await page.getByLabel('Пароль', { exact: true }).fill(value)
  await expect(page.getByRole('button', { name: 'Войти', exact: true })).toBeEnabled()
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
}

test.describe.serial('real backend authentication', () => {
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
    await page.getByLabel('Новый пароль', { exact: true }).fill(password + '-changed')
    await page.getByLabel('Повторите новый пароль', { exact: true }).fill(password + '-changed')
    await page.getByRole('button', { name: 'Сохранить и продолжить' }).click()
    await expect(page.getByRole('heading', { name: 'Обзор', exact: true })).toBeVisible()
    const cookie = (await context.cookies()).find(c => c.name === 'VZLJOT_SESSION')!
    expect(cookie.value).not.toBe(oldCookie.value)
    expect((await page.request.get('/api/v1/devices')).status()).toBe(200)
    await page.getByRole('button', { name: /Состояние интеграций:/ }).click()
    await expect(page.getByRole('heading', { name: 'Пилот: СПТ940' })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Обновить пилотный снимок' })).toBeDisabled()
    await page.getByRole('button', { name: 'Найти приборы СПТ940' }).click()
    await expect(page.getByRole('alert')).toContainText('Подключение Vzljot отключено.')
    await page.getByRole('button', { name: /Verification Admin/ }).click()
    await page.getByRole('button', { name: 'Выйти из системы' }).click()
    await expect(page.getByRole('heading', { name: 'Вход в систему' })).toBeVisible()
    expect((await page.request.get('/api/v1/devices')).status()).toBe(401)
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

})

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
})

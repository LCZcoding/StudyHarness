import { expect, test } from '@playwright/test'

const documentId = '00000000-0000-4000-8000-000000000001'
const readerPath = `/materials/documents/${documentId}`
const documentApi = `/api/study-documents/${documentId}`
const slideApi = `${documentApi}/pages/1/slide-page`
const accounts = {
  alice: { userId: '11111111-1111-4111-8111-111111111111', username: 'alice' },
  bob: { userId: '22222222-2222-4222-8222-222222222222', username: 'bob' }
}
const slideImage = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aTBsAAAAASUVORK5CYII=', 'base64')

test('reuses a PowerPoint page for its account and fetches it again after switching accounts', async ({ page }) => {
  let account = accounts.alice
  const downloads = []

  await page.route('**/api/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/auth/session') {
      return account ? route.fulfill({ json: account }) : route.fulfill({ status: 401, json: {} })
    }
    if (path === '/api/auth/logout') {
      account = null
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/auth/login') {
      account = accounts[route.request().postDataJSON().username]
      return route.fulfill({ json: account })
    }
    if (path === documentApi) {
      return route.fulfill({ json: { id: documentId, filename: 'Cache sample.pptx', format: 'PPTX', pageCount: 1 } })
    }
    if (path === '/api/annotations') return route.fulfill({ json: [] })
    if (path === slideApi) {
      // Both accounts can open the same URL so the test exercises cache isolation after authorization.
      downloads.push(account.username)
      const form = new FormData()
      form.set('metadata', JSON.stringify({ text: `${account.username} private slide`, boxes: [] }))
      form.set('image', new Blob([slideImage], { type: 'image/png' }), 'slide.png')
      const response = new Response(form)
      return route.fulfill({
        contentType: response.headers.get('content-type'),
        body: Buffer.from(await response.arrayBuffer())
      })
    }
    return route.fulfill({ status: 404, json: { message: `Unexpected test request: ${path}` } })
  })

  const pageText = page.getByLabel('可选中的页面文字')
  await page.goto(readerPath)
  await expect(pageText).toHaveText('alice private slide')
  await expect.poll(() => page.evaluate(async (url) => Boolean(await caches.match(url)), slideApi)).toBe(true)

  await page.reload()
  await expect(pageText).toHaveText('alice private slide')
  expect(downloads).toEqual(['alice'])

  await page.goto('/')
  await page.getByRole('button', { name: '登出', exact: true }).click()
  await expect(page.getByRole('link', { name: '登录', exact: true })).toBeVisible()
  await page.goto(readerPath)
  await page.getByPlaceholder('请输入用户名').fill('bob')
  await page.getByPlaceholder('请输入密码').fill('test-password')
  await page.getByRole('button', { name: '登录', exact: true }).click()

  await expect(pageText).toHaveText('bob private slide')
  expect(downloads).toEqual(['alice', 'bob'])
})

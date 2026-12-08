import { openDocumentCache, saveDocumentCacheEntry, SLIDE_PAGES } from './documentCache.js'

export const PREFETCH_BUSY = Symbol('prefetch busy')

async function readPage(response) {
  const form = await response.formData()
  const image = form.get('image')
  const metadata = form.get('metadata')
  if (!(image instanceof Blob) || typeof metadata !== 'string') throw new Error('课件预览格式不正确')
  const { text, boxes } = JSON.parse(metadata)
  if (!Array.isArray(boxes) || (text !== null && typeof text !== 'string')) throw new Error('课件文字格式不正确')
  return { image, text, boxes, size: image.size + new Blob([metadata]).size }
}

export async function loadSlidePage(url, userId, signal, prefetch = false) {
  signal.throwIfAborted()
  const cache = await openDocumentCache(SLIDE_PAGES, userId)
  if (cache) {
    const saved = await cache.match(url).catch(() => null)
    if (saved) {
      try {
        const page = await readPage(saved)
        signal.throwIfAborted()
        return page
      } catch (error) {
        if (signal.aborted) throw error
        await cache.delete(url).catch(() => {})
      }
    }
  }

  const response = await fetch(prefetch ? `${url}?prefetch=true` : url, { credentials: 'same-origin', signal })
  if (prefetch && response.status === 204) return PREFETCH_BUSY
  if (!response.ok) {
    const data = await response.json().catch(() => null)
    const error = new Error(data?.message || (response.status === 503 ? '文档处理繁忙，请稍后重试' : '课件预览加载失败'))
    error.status = response.status
    throw error
  }
  const saved = cache && response.clone()
  const page = await readPage(response)
  signal.throwIfAborted()
  if (saved) {
    void saveDocumentCacheEntry(cache, SLIDE_PAGES, userId, url, saved, page.size, () => !signal.aborted)
  }
  return page
}

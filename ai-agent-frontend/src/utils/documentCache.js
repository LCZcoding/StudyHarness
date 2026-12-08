export const PDF_FILES = { name: 'study-pdf-files-v1', entries: 30, bytes: 150 * 1024 * 1024 }
export const SLIDE_PAGES = { name: 'study-slide-pages-v1', bytes: 150 * 1024 * 1024 }

const SIZE_HEADER = 'X-Study-Page-Size'
const storageWrites = new Map()
const cacheName = (policy, userId) => `${policy.name}:${userId}`
const documentDeletions = typeof window !== 'undefined' && typeof BroadcastChannel === 'function'
  ? new BroadcastChannel('study-document-deletions')
  : null

export async function openDocumentCache(policy, userId) {
  if (!userId) return null
  try {
    return await globalThis.caches?.open(cacheName(policy, userId))
  } catch {
    return null
  }
}

export function saveDocumentCacheEntry(cache, policy, userId, url, response, size, canSave) {
  if (!cache || size > policy.bytes) return Promise.resolve()
  const name = cacheName(policy, userId)
  const write = async () => {
    if (!canSave()) return
    // Store the size on the local key so eviction doesn't open the cached bodies.
    await cache.put(new Request(url, { headers: { [SIZE_HEADER]: String(size) } }), response)
    const entries = await cache.keys()
    const sizes = entries.map(entry => Number(entry.headers.get(SIZE_HEADER)) || 2 * 1024 * 1024)
    const entryLimit = policy.entries ?? Infinity
    let total = sizes.reduce((sum, bytes) => sum + bytes, 0)
    let oldest = 0
    while (entries.length - oldest > entryLimit || total > policy.bytes) {
      total -= sizes[oldest++]
    }
    await Promise.all(entries.slice(0, oldest).map(entry => cache.delete(entry)))
  }

  return queueCacheWrite(name, write)
}

function queueCacheWrite(name, write) {
  if (globalThis.navigator?.locks) return navigator.locks.request(name, write).catch(() => {})
  const job = (storageWrites.get(name) || Promise.resolve()).then(write).catch(() => {})
  storageWrites.set(name, job)
  return job.finally(() => {
    if (storageWrites.get(name) === job) storageWrites.delete(name)
  })
}

export function announceStudyDocumentDeletion(userId, documentId) {
  documentDeletions?.postMessage({ userId, documentId })
}

export function onStudyDocumentDeleted(callback) {
  const listener = ({ data }) => callback(data)
  documentDeletions?.addEventListener('message', listener)
  return () => documentDeletions?.removeEventListener('message', listener)
}

export async function forgetStudyDocument(userId, documentUrl) {
  if (!userId) return
  const prefix = new URL(documentUrl + '/', window.location.origin).href
  await Promise.all([PDF_FILES, SLIDE_PAGES].map(policy => queueCacheWrite(cacheName(policy, userId), async () => {
    const cache = await openDocumentCache(policy, userId)
    if (!cache) return
    const keys = await cache.keys()
    await Promise.all(keys.filter(key => key.url.startsWith(prefix)).map(key => cache.delete(key)))
  })))
}

export async function forgetDocumentCaches(userId) {
  if (!userId) return
  await Promise.all([PDF_FILES, SLIDE_PAGES].map(policy => globalThis.caches?.delete(cacheName(policy, userId))))
}

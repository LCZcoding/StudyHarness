import { openDocumentCache, PDF_FILES, saveDocumentCacheEntry } from './documentCache.js'

const PDF_TYPE = 'application/pdf'

function savePdf(cache, url, userId, file, canSave) {
  return saveDocumentCacheEntry(cache, PDF_FILES, userId, url,
    new Response(file, { headers: { 'Content-Type': PDF_TYPE } }), file.size, canSave)
}

export async function saveUploadedPdf(url, userId, file, canSave) {
  if (!canSave()) return
  const cache = await openDocumentCache(PDF_FILES, userId)
  await savePdf(cache, url, userId, file, canSave)
}

async function downloadPdf(url, signal, onProgress) {
  const response = await fetch(url, { credentials: 'same-origin', cache: 'no-store', signal })
  if (response.status !== 200 || response.headers.get('Content-Type')?.split(';')[0] !== PDF_TYPE) {
    const error = new Error('PDF 下载失败')
    error.status = response.status
    throw error
  }
  const total = response.headers.has('Content-Encoding') ? 0 : Number(response.headers.get('Content-Length')) || 0
  onProgress(0, total)
  if (!response.body) return response.blob()

  const reader = response.body.getReader()
  const chunks = []
  let loaded = 0
  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      chunks.push(value)
      loaded += value.byteLength
      onProgress(loaded, total)
    }
  } finally {
    reader.releaseLock()
  }
  if (!loaded || (total && loaded !== total)) throw new Error('PDF 下载不完整')
  return new Blob(chunks, { type: PDF_TYPE })
}

export async function loadPdfFile(url, userId, signal, onProgress) {
  const cache = await openDocumentCache(PDF_FILES, userId)
  const saved = await cache?.match(url).then(response => response?.blob()).catch(() => null)
  signal.throwIfAborted()
  if (saved?.size) return saved

  onProgress(0, 0)
  const file = await downloadPdf(url, signal, onProgress)
  signal.throwIfAborted()
  await savePdf(cache, url, userId, file, () => !signal.aborted)
  signal.throwIfAborted()
  return file
}

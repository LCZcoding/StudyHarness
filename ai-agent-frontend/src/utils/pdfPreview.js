import { getDocument, GlobalWorkerOptions } from 'pdfjs-dist/legacy/build/pdf.mjs'
import workerUrl from 'pdfjs-dist/legacy/build/pdf.worker.min.mjs?url'

GlobalWorkerOptions.workerSrc = workerUrl

const MAX_SIDE = 1500
const PDF_PREVIEW_CACHE_PAGES = 4
const PDF_LOOKAHEAD = 2
const MAX_PREVIEW_TEXT = 80_000
const pdfAssets = `${import.meta.env.BASE_URL}pdf-assets/`

export function openPdf(data, signal) {
  signal?.throwIfAborted()
  const task = getDocument({
    data,
    cMapUrl: `${pdfAssets}cmaps/`,
    iccUrl: `${pdfAssets}iccs/`,
    standardFontDataUrl: `${pdfAssets}standard_fonts/`,
    wasmUrl: `${pdfAssets}wasm/`
  })
  signal?.addEventListener('abort', () => void task.destroy().catch(() => {}), { once: true })
  return task.promise
}

async function renderPdfPage(pdf, number, signal) {
  const page = await pdf.getPage(number)
  signal.throwIfAborted()
  const size = page.getViewport({ scale: 1 })
  const viewport = page.getViewport({ scale: Math.min(3, MAX_SIDE / Math.max(size.width, size.height)) })
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, Math.round(viewport.width))
  canvas.height = Math.max(1, Math.round(viewport.height))
  const task = page.render({ canvas, viewport })
  const cancel = () => task.cancel()
  signal.addEventListener('abort', cancel, { once: true })
  try {
    await task.promise
    return canvas
  } finally {
    signal.removeEventListener('abort', cancel)
  }
}

export function createPdfPageReader(pdf, signal) {
  const previews = new Map()
  let activePage = 0

  function discard(number, entry) {
    previews.delete(number)
    entry.controller.abort()
  }

  function load(number) {
    let entry = previews.get(number)
    if (entry) {
      previews.delete(number)
      previews.set(number, entry)
      return entry.ready
    }
    const controller = new AbortController()
    entry = { controller, rendered: false, ready: null }
    entry.ready = renderPdfPage(pdf, number, controller.signal).then(canvas => {
      entry.rendered = true
      return canvas
    }).catch(error => {
      if (previews.get(number) === entry) previews.delete(number)
      throw error
    })
    previews.set(number, entry)
    if (previews.size > PDF_PREVIEW_CACHE_PAGES) {
      for (const [oldPage, oldEntry] of previews) {
        if (oldPage !== activePage && oldPage !== number) {
          discard(oldPage, oldEntry)
          break
        }
      }
    }
    return entry.ready
  }

  signal.addEventListener('abort', () => {
    for (const [number, entry] of previews) discard(number, entry)
  }, { once: true })

  return {
    show(number) {
      signal.throwIfAborted()
      activePage = number
      const ready = previews.get(number)?.rendered
      for (const [pendingPage, entry] of previews) {
        if (!entry.rendered && pendingPage !== number && (!ready || pendingPage < number || pendingPage > number + PDF_LOOKAHEAD)) {
          discard(pendingPage, entry)
        }
      }
      return load(number)
    },
    async warmNext(number) {
      const last = Math.min(pdf.numPages, number + PDF_LOOKAHEAD)
      for (let next = number + 1; next <= last; next++) {
        if (signal.aborted || activePage !== number || document.hidden) return
        try {
          await load(next)
        } catch {
          return
        }
      }
    },
    async text(number) {
      const page = await pdf.getPage(number)
      return (await pageText(page)).slice(0, MAX_PREVIEW_TEXT)
    }
  }
}

async function pageText(page) {
  const { items } = await page.getTextContent()
  return items.map(item => item.str == null ? '' : item.str + (item.hasEOL ? '\n' : ' ')).join('').trim()
}

export async function extractPdfText(file) {
  const controller = new AbortController()
  try {
    const pdf = await openPdf(await file.arrayBuffer(), controller.signal)
    const pages = []
    let length = 0
    for (let number = 1; number <= pdf.numPages; number++) {
      const page = await pdf.getPage(number)
      const text = await pageText(page)
      length += text.length + 2
      if (length > 200_000) return null
      pages.push(text)
      page.cleanup()
    }
    return pages.join('\n\n').trim()
  } finally {
    controller.abort()
  }
}

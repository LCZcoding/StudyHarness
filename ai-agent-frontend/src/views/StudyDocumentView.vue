<template>
  <div class="document-reader">
    <header class="reader-head">
      <div class="document-heading">
        <RouterLink class="back" :to="{ name: 'materials', query: { folder: route.query.folder } }">← 资料库</RouterLink>
        <h1>{{ detail?.filename || '文档阅读' }}</h1>
      </div>
      <nav v-if="detail" class="pagination" aria-label="文档页码">
        <button type="button" class="control" aria-label="上一页" :disabled="page === 1 || asking" @click="go(page - 1)">‹</button>
        <select aria-label="跳转到页码" :value="page" :disabled="asking" @change="go(Number($event.target.value))">
          <option v-for="n in detail.pageCount" :key="n" :value="n">
            第 {{ n }} / {{ detail.pageCount }} {{ unit }}{{ counts.get(n) ? ' · ' + counts.get(n) + ' 条批注' : '' }}
          </option>
        </select>
        <button type="button" class="control" aria-label="下一页" :disabled="page === detail.pageCount || asking" @click="go(page + 1)">›</button>
      </nav>
    </header>

    <p v-if="detailError" class="notice" role="alert">{{ detailError }}</p>
    <p v-else-if="!detail" class="notice" role="status">正在加载文档…</p>
    <main v-else class="reader-body">
      <section class="preview">
        <div class="preview-tools">
          <span>{{ detail.format }} · 第 {{ page }} {{ unit }}</span>
          <div class="controls">
            <button type="button" class="control" :disabled="!previewUrl || asking" @click="pickWholePage">整页问 AI</button>
            <button
              type="button" class="control outline" :disabled="!previewUrl || asking" :aria-pressed="selecting"
              @click="toggleRegion"
            >{{ selecting ? '取消框选' : '框选问 AI' }}</button>
          </div>
        </div>
        <p v-if="selecting" class="selection-hint" role="status">在图像上拖动，框住要让 AI 阅读的区域。</p>
        <div ref="previewBox" class="desk">
          <StudyPagePreview
            v-if="previewUrl" :key="previewUrl" :src="previewUrl" :label="'第 ' + page + ' ' + unit + '预览'"
            :selecting="selecting" :region="shownRegion" @region="pickRegion"
            :text-boxes="pageText ? textBoxes : []" :page-text="pageText" :text-range="shownTextRange"
            :text-selection-disabled="asking" @text-selection="setPreviewSelection"
          >
            <div
              v-if="previewSelection" class="slide-ask" :class="{ 'slide-ask-open': inlineQuestion }"
              :style="inlineQuestionPosition" @pointerdown.stop @keydown.esc.prevent.stop="closePreviewQuestion"
            >
              <p v-if="previewSelection.quote.length > MAX_TEXT_QUOTE" class="slide-ask-limit" role="status">
                最多引用 {{ MAX_TEXT_QUOTE }} 字，请缩小选区。
              </p>
              <button v-else-if="!inlineQuestion" type="button" class="control send slide-ask-trigger" @click="pickPreviewText">
                问 AI
              </button>
              <form v-else class="inline-composer" @submit.prevent="submit">
                <div class="section-head">
                  <label for="slide-question">问 AI</label>
                  <button type="button" class="text-action" :disabled="asking" @click="closePreviewQuestion">取消</button>
                </div>
                <blockquote class="citation">{{ previewSelection.quote }}</blockquote>
                <textarea
                  id="slide-question" ref="inlineQuestionBox" v-model="question" rows="2" maxlength="500" :disabled="asking"
                  aria-label="就选中文字提问" placeholder="你想了解什么？"
                ></textarea>
                <p v-if="askError" class="error" role="alert">{{ askError }}</p>
                <button type="submit" class="control send" :disabled="!question.trim() || asking">
                  {{ asking ? '正在生成批注…' : '生成批注' }}
                </button>
              </form>
            </div>
          </StudyPagePreview>
          <p v-else-if="previewError" class="notice" role="alert">{{ previewError }}</p>
          <p v-else class="notice" role="status">正在生成页面预览…</p>
        </div>
      </section>

      <aside ref="margin" class="margin" aria-label="本页文字与批注">
        <section class="text-panel">
          <div class="section-head">
            <h2>本页文字</h2>
            <button
              v-if="draftSelection" type="button" class="text-action" :disabled="asking"
              @pointerdown.prevent @click="pickText()"
            >引用所选文字 →</button>
          </div>
          <p v-if="textLoading" class="hint">正在提取文字…</p>
          <p v-else-if="textError" class="hint" role="alert">{{ textError }}</p>
          <p v-else-if="!pageText" class="hint">这页没有可选文字，可用整页或框选提问。</p>
          <template v-else>
            <p class="hint">选中文字后，点击「引用所选文字」。</p>
            <div
              ref="textBox" class="page-text" tabindex="0" aria-label="可选中的页面文字"
              @pointerup="readSelection" @keyup="readSelection"
            ><template v-for="(segment, i) in textSegments" :key="i"><mark v-if="segment.hit">{{ segment.text }}</mark><template v-else>{{ segment.text }}</template></template></div>
          </template>
        </section>

        <form v-if="!inlineQuestion && !choice?.parentId" class="composer" @submit.prevent="submit">
          <div class="section-head">
            <label for="document-question">问 AI</label>
            <button v-if="choice" type="button" class="text-action" :disabled="asking" @click="clearChoice">清除引用</button>
          </div>
          <blockquote v-if="choice" class="citation">{{ choice.quote }}</blockquote>
          <textarea
            id="document-question" ref="questionBox" v-model="question" rows="3" maxlength="500" :disabled="asking"
            :placeholder="choice ? '你想了解什么？' : '先选中文字、整页或框选区域'"
          ></textarea>
          <p v-if="askError" class="error" role="alert">{{ askError }}</p>
          <button type="submit" class="control send" :disabled="!choice || !question.trim() || asking">
            {{ asking ? '正在生成批注…' : '生成批注' }}
          </button>
        </form>

        <section class="annotations" @pointerup="readFollowUpSelection" @keyup="readFollowUpSelection">
          <div class="section-head">
            <h2>本页批注</h2>
            <span class="count">{{ pageAnnotations.length }}</span>
          </div>
          <p v-if="annotationError" class="error" role="alert">{{ annotationError }}</p>
          <p v-if="annotationsLoading" class="hint">正在加载批注…</p>
          <p v-else-if="!annotationError && !pageAnnotations.length" class="hint">这页还没有批注。</p>
          <p v-if="pageAnnotations.length" class="hint">在批注答案里选中文字即可继续追问。</p>
          <div v-for="note in pageAnnotations" :key="note.id" class="saved-card">
            <button
              v-if="note.blockKey !== 'p-' + page + '-v'"
              type="button" class="text-action locate" :aria-pressed="activeAnnotation?.id === note.id"
              @click="locate(note)"
            >{{ Number.isInteger(textOffsetOf(note)) ? '定位文字' : '定位选区' }}</button>
            <AnnotationCard :annotation="note" :answer-limit="16000" @changed="loadAnnotations" @error="annotationError = $event">
              <template #answer="{ annotation }">
                <DocumentAnnotationAnswer :text="annotation.answer" :quotes="annotation.children.map(child => child.quote)" />
              </template>
            </AnnotationCard>
          </div>
        </section>
      </aside>
    </main>
    <form v-if="choice?.parentId" ref="followUpPanel" class="inline-composer follow-up-ask" :style="followUpPosition"
      @submit.prevent="submit" @keydown.esc.prevent.stop="cancelFollowUp">
      <div class="section-head">
        <label for="document-follow-up">在解释里追问</label>
        <button type="button" class="text-action" :disabled="asking" @click="cancelFollowUp">取消</button>
      </div>
      <blockquote class="citation">{{ choice.quote }}</blockquote>
      <textarea id="document-follow-up" v-model="question" rows="3" maxlength="500" :disabled="asking"
        placeholder="你想继续了解什么？" @keydown.ctrl.enter.prevent="submit" @keydown.meta.enter.prevent="submit"
      ></textarea>
      <p v-if="askError" class="error" role="alert">{{ askError }}</p>
      <button type="submit" class="control send" :disabled="!question.trim() || asking">
        {{ asking ? '正在追问…' : '追问' }}
      </button>
    </form>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AnnotationCard from '../components/AnnotationCard.vue'
import DocumentAnnotationAnswer from '../components/DocumentAnnotationAnswer.vue'
import StudyPagePreview from '../components/StudyPagePreview.vue'
import { getStudyDocument, getStudyPagePreview, getStudyPageText, getStudyPageTextLayer } from '../api/studyDocuments.js'
import { ask, get as getAnnotations } from '../api/annotations.js'
import { messageOf, redirectOn401 } from '../utils/apiError.js'
import { computeAskPosition } from '../utils/annotationAskPosition.js'
import { provideExpandedIds } from '../utils/annotationExpand.js'
import { buildAnnotationTree, depthOf } from '../utils/annotationResolve.js'

const route = useRoute()
const router = useRouter()
const id = computed(() => route.params.documentId)
const detail = ref(null)
const detailError = ref('')
const unit = computed(() => detail.value?.format === 'PDF' ? '页' : '张')
const page = computed(() => {
  const n = Number(route.query.page)
  return Number.isInteger(n) && n >= 1 && n <= detail.value?.pageCount ? n : 1
})

const previewUrl = ref('')
const previewError = ref('')
const pageText = ref('')
const textBoxes = ref([])
const textLoading = ref(false)
const textError = ref('')
const textBox = ref(null)
const previewBox = ref(null)
const margin = ref(null)
const questionBox = ref(null)
const inlineQuestionBox = ref(null)
const followUpPanel = ref(null)
const followUpPosition = ref({})
const selecting = ref(false)
const draftSelection = ref(null)
const previewSelection = ref(null)
const inlineQuestion = ref(false)
const choice = ref(null)
const question = ref('')
const asking = ref(false)
const askError = ref('')
const activeAnnotation = ref(null)
const annotations = ref([])
const expanded = provideExpandedIds()
const annotationError = ref('')
const annotationsLoading = ref(false)
let annotationRequest = 0
const previews = new Map()
const PAGE_CACHE_SIZE = 8
const MAX_TEXT_QUOTE = 300

function loadPreview(documentId, number) {
  const hit = previews.get(number)
  if (hit) {
    previews.delete(number)
    previews.set(number, hit)
    return hit.promise
  }

  const controller = new AbortController()
  const entry = { controller, promise: null }
  entry.promise = getStudyPagePreview(documentId, number, controller.signal).catch(error => {
    if (previews.get(number) === entry) previews.delete(number)
    throw error
  })
  previews.set(number, entry)
  if (previews.size > PAGE_CACHE_SIZE) {
    const [page, oldest] = previews.entries().next().value
    previews.delete(page)
    oldest.controller.abort()
  }
  return entry.promise
}

const pageOf = (note) => Number(/^p-(\d+)(?:-|$)/.exec(note.blockKey)?.[1])
const textOffsetOf = (note) => Number(/^p-\d+-t-(\d+)$/.exec(note.blockKey)?.[1])
const annotationTree = computed(() => buildAnnotationTree(annotations.value))
const pageAnnotations = computed(() => [...annotationTree.value.values()]
  .filter(note => !note.parentId && pageOf(note) === page.value))
const counts = computed(() => {
  const result = new Map()
  for (const note of annotations.value) {
    if (note.parentId) continue
    const number = pageOf(note)
    result.set(number, (result.get(number) || 0) + 1)
  }
  return result
})
const savedTextRange = computed(() => {
  const note = activeAnnotation.value
  const offset = note ? textOffsetOf(note) : choice.value?.offset
  const quote = note?.quote || choice.value?.quote
  if (!Number.isInteger(offset) || !quote || !pageText.value.startsWith(quote, offset)) return null
  return { offset, end: offset + quote.length, quote }
})
const shownTextRange = computed(() => previewSelection.value || savedTextRange.value)
const inlineQuestionPosition = computed(() => {
  const { x, y, height } = previewSelection.value
  const above = y > 0.55
  return { '--ask-x': `${x * 100}%`, '--ask-y': `${(above ? y : y + height) * 100}%`,
    '--ask-shift': above ? 'calc(-100% - 6px)' : '6px' }
})
const textSegments = computed(() => {
  const text = pageText.value
  if (!savedTextRange.value) return [{ text, hit: false }]
  const { offset, end, quote } = savedTextRange.value
  return [
    { text: text.slice(0, offset), hit: false },
    { text: quote, hit: true },
    { text: text.slice(end), hit: false }
  ]
})
const shownRegion = computed(() => {
  if (!activeAnnotation.value) return choice.value?.region || null
  const match = /^p-\d+-v-(\d+)-(\d+)-(\d+)-(\d+)$/.exec(activeAnnotation.value.blockKey)
  if (!match) return null
  const [, x, y, width, height] = match.map(Number)
  return { x, y, width, height }
})

watch(id, async (documentId, _, onCleanup) => {
  let current = true
  onCleanup(() => {
    current = false
    for (const entry of previews.values()) entry.controller.abort()
    previews.clear()
  })
  detail.value = null
  detailError.value = ''
  annotations.value = []
  expanded.clear()
  if (!documentId) return
  loadAnnotations()
  try {
    const document = await getStudyDocument(documentId)
    if (current) detail.value = document
  } catch (e) {
    if (current && !redirectOn401(e, router, route)) {
      detailError.value = messageOf(e, '文档加载失败')
    }
  }
}, { immediate: true })

watch([() => detail.value?.id, page], ([documentId, number], _, onCleanup) => {
  const controller = new AbortController()
  const { signal } = controller
  onCleanup(() => {
    controller.abort()
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  })
  previewUrl.value = ''
  previewError.value = ''
  pageText.value = ''
  textBoxes.value = []
  textError.value = ''
  textLoading.value = !!documentId
  question.value = ''
  clearChoice()
  if (!documentId) return
  loadPreview(documentId, number).then(blob => {
    if (signal.aborted) return
    previewUrl.value = URL.createObjectURL(blob)
    if (number < detail.value?.pageCount) {
      loadPreview(documentId, number + 1).catch(() => {})
    }
  }).catch(e => {
    if (!signal.aborted && !redirectOn401(e, router, route)) {
      previewError.value = '这一页无法预览。可尝试重新加载文档。'
    }
  })
  getStudyPageText(documentId, number, signal).then(({ text }) => {
    if (!signal.aborted) pageText.value = text
  }).catch(e => {
    if (!signal.aborted && !redirectOn401(e, router, route)) {
      textError.value = messageOf(e, '这一页的文字加载失败')
    }
  }).finally(() => {
    if (!signal.aborted) textLoading.value = false
  })
  if (detail.value.format !== 'PDF') {
    getStudyPageTextLayer(documentId, number, signal).then(({ boxes }) => {
      if (!signal.aborted) textBoxes.value = boxes
    }).catch(e => {
      if (!signal.aborted) redirectOn401(e, router, route)
    })
  }
}, { immediate: true })

async function loadAnnotations() {
  const documentId = id.value
  const request = ++annotationRequest
  annotationError.value = ''
  annotationsLoading.value = true
  try {
    const rows = await getAnnotations('DOCUMENT', documentId)
    if (request === annotationRequest && documentId === id.value) {
      annotations.value = rows
      activeAnnotation.value = rows.find(note => note.id === activeAnnotation.value?.id) || null
      if (choice.value?.parentId && !annotationTree.value.has(choice.value.parentId)) cancelFollowUp()
    }
  } catch (e) {
    if (request === annotationRequest && documentId === id.value && !redirectOn401(e, router, route)) {
      annotationError.value = messageOf(e, '批注加载失败')
    }
  } finally {
    if (request === annotationRequest) annotationsLoading.value = false
  }
}

function go(number) {
  router.replace({ query: { ...route.query, page: String(number) } })
}

function readSelection() {
  const selection = window.getSelection()
  const container = textBox.value
  draftSelection.value = null
  if (!selection?.rangeCount || selection.isCollapsed || !container?.contains(selection.anchorNode)
      || !container.contains(selection.focusNode)) return
  const range = selection.getRangeAt(0)
  const raw = range.toString()
  const quote = raw.trim()
  if (!quote) return
  const prefix = document.createRange()
  prefix.selectNodeContents(container)
  prefix.setEnd(range.startContainer, range.startOffset)
  const offset = prefix.toString().length + raw.length - raw.trimStart().length
  draftSelection.value = { quote, offset }
}

function readFollowUpSelection(event) {
  if (asking.value || event.target.closest?.('button, textarea, input')) return
  const selection = window.getSelection()
  if (!selection?.rangeCount || selection.isCollapsed) return
  const answerOf = node => (node instanceof Element ? node : node?.parentElement)?.closest('.answer')
  const answer = answerOf(selection.anchorNode)
  if (!answer || answer !== answerOf(selection.focusNode) || !event.currentTarget.contains(answer)) return

  const parentId = Number(answer.closest('[data-annotation-id]')?.dataset.annotationId)
  const parent = annotationTree.value.get(parentId)
  const quote = selection.toString().trim()
  if (!parent || !quote) return
  if (quote.length > MAX_TEXT_QUOTE || depthOf(annotations.value, parentId) >= 8) {
    annotationError.value = quote.length > MAX_TEXT_QUOTE
      ? '选中的文字最多 300 字，请选短一点'
      : '追问链最多 8 层'
    return
  }

  const range = selection.getRangeAt(0).cloneRange()
  selection.removeAllRanges()
  closePreviewQuestion()
  selecting.value = false
  draftSelection.value = null
  annotationError.value = ''
  askError.value = ''
  question.value = ''
  choice.value = { key: parent.blockKey, quote, parentId, range }
}

watch(() => choice.value?.range, (range, _, onCleanup) => {
  if (!range || !followUpPanel.value) return
  const position = () => {
    const selection = range.getBoundingClientRect()
    const rail = margin.value.getBoundingClientRect()
    const panel = followUpPanel.value.getBoundingClientRect()
    const { left, top } = computeAskPosition({
      viewport: { width: window.innerWidth, height: window.innerHeight }, selection, rail, panel
    })
    followUpPosition.value = { left: `${left}px`, top: `${top}px` }
  }
  position()
  followUpPanel.value.querySelector('textarea')?.focus({ preventScroll: true })
  window.addEventListener('scroll', position, true)
  window.addEventListener('resize', position)
  onCleanup(() => {
    window.removeEventListener('scroll', position, true)
    window.removeEventListener('resize', position)
  })
}, { flush: 'post' })

function cancelFollowUp() {
  if (asking.value) return
  choice.value = null
  question.value = ''
  askError.value = ''
}

function choose(selection, besidePreview = false) {
  if (!besidePreview) closePreviewQuestion()
  if (choice.value?.parentId) cancelFollowUp()
  choice.value = selection
  selecting.value = false
  draftSelection.value = null
  activeAnnotation.value = null
  askError.value = ''
  nextTick(() => (besidePreview ? inlineQuestionBox : questionBox).value?.focus())
}

function pickText(selection = draftSelection.value, besidePreview = false) {
  if (!selection) return
  const { quote, offset } = selection
  if (quote.length > MAX_TEXT_QUOTE) {
    askError.value = `一次最多引用 ${MAX_TEXT_QUOTE} 字，请缩小选中文字的范围。`
    return
  }
  window.getSelection()?.removeAllRanges()
  choose({ quote, offset, key: ['p', page.value, 't', offset].join('-') }, besidePreview)
}

function setPreviewSelection(selection) {
  if (asking.value) return
  closePreviewQuestion()
  previewSelection.value = selection
  if (selection) activeAnnotation.value = null
}

function pickPreviewText() {
  inlineQuestion.value = true
  pickText(previewSelection.value, true)
}

function closePreviewQuestion() {
  if (asking.value) return
  if (inlineQuestion.value) {
    choice.value = null
    askError.value = ''
  }
  inlineQuestion.value = false
  previewSelection.value = null
}

function toggleRegion() {
  closePreviewQuestion()
  selecting.value = !selecting.value
}

function pickWholePage() {
  choose({ quote: '整页图像', key: 'p-' + page.value + '-v' })
}

function pickRegion(region) {
  choose({
    quote: '框选图像',
    key: ['p', page.value, 'v', region.x, region.y, region.width, region.height].join('-'),
    region
  })
}

function clearChoice() {
  inlineQuestion.value = false
  previewSelection.value = null
  choice.value = null
  selecting.value = false
  draftSelection.value = null
  activeAnnotation.value = null
  askError.value = ''
}

function locate(note) {
  closePreviewQuestion()
  if (choice.value?.parentId) cancelFollowUp()
  selecting.value = false
  activeAnnotation.value = note
  nextTick(() => {
    const anchor = Number.isInteger(textOffsetOf(note))
      ? previewBox.value?.querySelector('.slide-text-highlight') || textBox.value?.querySelector('mark') || textBox.value
      : previewBox.value
    anchor?.scrollIntoView({ block: 'nearest' })
  })
}

async function submit() {
  if (!choice.value || !question.value.trim() || asking.value) return
  const documentId = id.value
  const number = page.value
  const showAnswer = inlineQuestion.value
  const { key, quote, parentId } = choice.value
  asking.value = true
  askError.value = ''
  try {
    const note = await ask({ targetType: 'DOCUMENT', targetId: documentId, blockKey: key, quote,
      question: question.value.trim(), parentId })
    if (id.value !== documentId) return
    if (page.value === number) {
      const original = activeAnnotation.value
      question.value = ''
      clearChoice()
      activeAnnotation.value = parentId ? original : note
      if (parentId) expanded.openAll([parentId])
    }
    annotations.value = [...annotations.value.filter(row => row.id !== note.id), note]
    if ((showAnswer || parentId) && page.value === number) {
      nextTick(() => margin.value?.querySelector(`[data-annotation-id="${note.id}"]`)?.scrollIntoView({ block: 'nearest' }))
    }
    loadAnnotations()
  } catch (e) {
    if (id.value === documentId && !redirectOn401(e, router, route) && page.value === number) {
      askError.value = messageOf(e, '批注生成失败，请稍后重试')
    }
  } finally {
    asking.value = false
  }
}
</script>

<style scoped>
.document-reader {
  --paper: #f3f0e9;
  --panel: #fffefa;
  --edge: #ded8cc;
  --ink: #29271f;
  --muted: #696355;
  --accent: #76501b;
  height: 100%;
  display: flex;
  flex-direction: column;
  color: var(--ink);
  background: var(--paper);
}
.reader-head {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  justify-content: space-between;
  gap: 14px 24px;
  padding: 18px clamp(16px, 3vw, 38px);
  background: var(--panel);
  border-bottom: 1px solid var(--edge);
}
.document-heading { min-width: 0; }
.back { font-size: 13px; color: var(--accent); }
.back:hover { text-decoration: underline; }
h1 {
  margin: 5px 0 0;
  font: 600 clamp(20px, 2vw, 28px)/1.25 Georgia, 'Noto Serif SC', 'Songti SC', serif;
  overflow-wrap: anywhere;
}
.pagination, .controls { display: flex; align-items: center; gap: 6px; }
.pagination select, .control {
  min-height: 36px;
  padding: 6px 11px;
  border: 1px solid var(--edge);
  border-radius: 6px;
  background: var(--panel);
  color: var(--ink);
  font-size: 13px;
}
.pagination button { font-size: 20px; line-height: 1; }
.control:hover:enabled, .control[aria-pressed="true"] { background: #eee6d6; }
.control:disabled, .text-action:disabled { cursor: default; opacity: .5; }
.reader-body {
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(290px, 350px);
  flex: 1;
}
.preview, .margin { min-width: 0; overflow: auto; }
.preview-tools {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin: 0 auto;
  padding: 14px clamp(14px, 3vw, 32px);
  color: var(--muted);
  font-size: 13px;
}
.outline { color: var(--accent); border-color: #cbb68f; }
.desk { padding: 6px clamp(14px, 3vw, 32px) 26px; }
.slide-ask {
  --ask-width: 5rem;
  position: absolute;
  z-index: 1;
  left: clamp(0px, var(--ask-x), max(0px, calc(100% - var(--ask-width))));
  top: var(--ask-y);
  transform: translateY(var(--ask-shift));
  max-width: 100%;
}
.slide-ask-open { --ask-width: 18rem; width: min(100%, var(--ask-width)); }
.follow-up-ask {
  position: fixed;
  z-index: 5;
  width: min(340px, calc(100vw - 24px));
  max-height: calc(100dvh - 24px);
  overflow: auto;
}
.slide-ask-trigger { margin: 0; white-space: nowrap; box-shadow: 0 2px 8px #29271f38; }
.inline-composer, .slide-ask-limit {
  padding: 10px 12px;
  border: 1px solid var(--edge);
  border-radius: 6px;
  background: var(--panel);
  box-shadow: 0 3px 14px #29271f38;
}
.slide-ask-limit { width: max-content; max-width: 13rem; margin: 0; color: var(--accent); font-size: 12px; }
.selection-hint, .notice { margin: 0; padding: 4px 16px 12px; color: var(--muted); font-size: 13px; }
.notice { padding: 22px 16px; text-align: center; }
.margin { background: var(--panel); border-left: 1px solid var(--edge); }
.margin > * { padding: 18px; border-bottom: 1px solid var(--edge); }
.section-head { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
.section-head h2, .section-head label { margin: 0; font-size: 15px; font-weight: 700; }
.text-action { padding: 3px 0; color: var(--accent); font-size: 12px; text-decoration: underline; text-underline-offset: 3px; }
.hint, .error { margin: 7px 0 0; color: var(--muted); font-size: 12px; line-height: 1.5; }
.error { color: #8a321c; }
.page-text {
  margin-top: 10px;
  padding: 9px 10px;
  max-height: 186px;
  overflow: auto;
  border: 1px solid var(--edge);
  border-radius: 6px;
  background: #fbf9f3;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  user-select: text;
  font-size: 13px;
  line-height: 1.65;
}
.page-text mark { background: #f4d693; color: inherit; }
.citation {
  margin: 10px 0 0;
  padding: 5px 0 5px 9px;
  border-left: 2px solid #c49c50;
  color: var(--accent);
  max-height: 76px;
  overflow: auto;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  font-size: 12px;
}
.composer textarea, .inline-composer textarea {
  display: block;
  width: 100%;
  margin-top: 10px;
  padding: 8px 10px;
  border: 1px solid var(--edge);
  border-radius: 6px;
  resize: vertical;
  background: #fff;
  color: var(--ink);
  font-size: 13px;
}
.send { margin-top: 9px; color: #fff; background: #76501b; border-color: #76501b; }
.send:hover:enabled { background: #5e3e13; }
.count { color: var(--muted); font-size: 12px; }
.saved-card { margin-top: 11px; }
.locate { display: block; margin: 0 0 4px auto; }
@media (max-width: 820px) {
  .reader-body { display: block; overflow: auto; }
  .preview, .margin { overflow: visible; }
  .margin { border-left: 0; border-top: 1px solid var(--edge); }
}
</style>
